/*
 * Copyright (C) 2022 - 2025 Elytrium
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package net.elytrium.limboauth.socialaddon;

import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import net.elytrium.limboauth.LimboAuth;
import net.elytrium.limboauth.event.AuthUnregisterEvent;
import net.elytrium.limboauth.socialaddon.model.SocialPlayer;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.dao.DaoManager;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.table.TableUtils;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

@Plugin(id = "limboauth-social-addon", name = "Hydra Social", version = BuildConstants.ADDON_VERSION,
    authors = {"Elytrium", "HydraCraft"}, dependencies = {@Dependency(id = "limboauth"),
      @Dependency(id = "floodgate", optional = true)})
public final class Addon {
  private final ProxyServer server;
  private final Logger log;
  private final Path directory;
  private volatile Accounts accounts;
  private Portal portal;

  @Inject
  public Addon(ProxyServer server, Logger log, @DataDirectory Path directory) {
    this.server = server;
    this.log = log;
    this.directory = directory;
  }

  @Subscribe(order = com.velocitypowered.api.event.PostOrder.LAST)
  public void start(ProxyInitializeEvent event) throws Exception {
    LimboAuth auth = (LimboAuth) this.server.getPluginManager().getPlugin("limboauth").orElseThrow().getInstance().orElseThrow();
    var source = auth.getConnectionSource();
    TableUtils.createTableIfNotExists(source, SocialPlayer.class);
    net.elytrium.limboauth.thirdparty.com.j256.ormlite.dao.Dao<SocialPlayer, String> dao = DaoManager.createDao(source, SocialPlayer.class);
    auth.migrateDb(dao);
    Tokens tokens = new Tokens(source);
    this.accounts = new Accounts(dao, tokens, auth);
    java.nio.file.Files.createDirectories(this.directory);
    String url = System.getenv("SOCIAL_URL");
    if (url == null || !url.matches("https://[a-zA-Z0-9.-]+(:[0-9]+)?")) {
      this.log.warn("Configura SOCIAL_URL con el origen HTTPS sin barra final para activar las vinculaciones.");
      return;
    }
    this.portal = new Portal(url, this.accounts, tokens, this.log);
    boolean floodgate = this.server.getPluginManager().isLoaded("floodgate");
    if (floodgate) {
      this.portal.enableBedrock(this, this.server);
    }
    this.server.getEventManager().register(this, new RecoveryListener(auth, url, floodgate));
    SimpleCommand command = invocation -> {
      if (invocation.source() instanceof Player player && player.getCurrentServer().isPresent()) {
        try {
          this.portal.command(player, invocation.alias().toLowerCase(Locale.ROOT), invocation.arguments(), floodgate);
        } catch (Exception ex) {
          this.log.warn("Error de vinculación ({})", ex.getClass().getSimpleName());
          player.sendMessage(Component.text("No se pudo completar la operación."));
        }
      }
    };
    var manager = this.server.getCommandManager();
    manager.register(manager.metaBuilder("vincular").aliases("email", "newsletter", "desvincular").plugin(this).build(), command);
    manager.register(manager.metaBuilder("socialdiscord").plugin(this).build(), (SimpleCommand) invocation -> {
      if (invocation.source() == this.server.getConsoleCommandSource()
          && java.util.Arrays.equals(invocation.arguments(), new String[]{"registrar"})) {
        this.portal.registerDiscord();
      }
    });
    manager.register(manager.metaBuilder("socialnews").plugin(this).build(), (SimpleCommand) invocation -> {
      if (invocation.source() == this.server.getConsoleCommandSource()) {
        this.portal.campaign(this.directory, invocation.arguments());
      }
    });
    this.server.getScheduler().buildTask(this, () -> {
      this.portal.cleanup();
      tokens.cleanup();
    }).repeat(1, TimeUnit.MINUTES).schedule();
  }

  @Subscribe
  public void guard(LoginEvent event) {
    try {
      if (this.accounts != null && !this.accounts.legacyLock(event.getPlayer().getUsername().toLowerCase(Locale.ROOT))) {
        return;
      }
    } catch (Exception ex) {
      this.log.error("No se pudo verificar el bloqueo de la cuenta.");
    }
    event.setResult(com.velocitypowered.api.event.ResultedEvent.ComponentResult.denied(
        Component.text("Contacta con soporte para revisar la protección de tu cuenta.")));
  }

  @Subscribe
  public void joined(com.velocitypowered.api.event.player.ServerPostConnectEvent event) {
    if (this.portal != null && event.getPreviousServer() == null) {
      this.portal.resume(event.getPlayer());
    }
  }

  @Subscribe
  public void leave(DisconnectEvent event) {
    if (this.portal != null) {
      this.portal.leave(event.getPlayer());
    }
  }

  @Subscribe
  public void passwordChanged(net.elytrium.limboauth.event.ChangePasswordEvent event) throws Exception {
    String name = event.getPlayerInfo().getLowercaseNickname();
    if (this.portal != null) {
      this.portal.cancel(name);
    }
    this.accounts.passwordChanged(name);
  }

  @Subscribe
  public void unregister(AuthUnregisterEvent event) throws Exception {
    String name = event.getNickname().toLowerCase(Locale.ROOT);
    if (this.portal != null) {
      this.portal.cancel(name);
    }
    this.accounts.remove(name);
  }

  @Subscribe
  public void stop(ProxyShutdownEvent event) {
    if (this.portal != null) {
      this.portal.close();
    }
  }
}
