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

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.proxy.Player;
import java.util.List;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.command.LimboCommandMeta;
import net.elytrium.limboauth.LimboAuth;
import net.elytrium.limboauth.event.AuthPluginReloadEvent;
import net.elytrium.limboauth.event.PreAuthorizationEvent;
import net.elytrium.limboauth.event.PreEvent;
import net.elytrium.limboauth.event.PreRegisterEvent;
import net.elytrium.limboauth.event.TaskEvent;
import net.elytrium.limboauth.handler.AuthSessionHandler;
import net.elytrium.limboauth.model.RegisteredPlayer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;

final class RecoveryListener {
  private final LimboAuth auth;
  private final String url;
  private final boolean floodgate;
  private Limbo registered;

  RecoveryListener(LimboAuth auth, String origin, boolean floodgate) {
    this.auth = auth;
    this.url = origin + "/recuperar";
    this.floodgate = floodgate;
    this.register();
  }

  private synchronized void register() {
    Limbo server = this.auth.getAuthServer();
    if (server != this.registered) {
      server.registerCommand(new LimboCommandMeta(List.of("recuperar")));
      this.registered = server;
    }
  }

  @Subscribe
  public void reload(AuthPluginReloadEvent event) {
    this.register();
  }

  @Subscribe(order = PostOrder.LAST)
  public void login(PreAuthorizationEvent event) {
    this.spawn(event, event.getPlayerInfo());
  }

  @Subscribe(order = PostOrder.LAST)
  public void registerPlayer(PreRegisterEvent event) {
    this.spawn(event, null);
  }

  private void spawn(PreEvent event, RegisteredPlayer info) {
    intercept(event, () -> this.startSession(event.getPlayer(), info));
  }

  private void startSession(Player player, RegisteredPlayer info) {
    // All credentials and authentication state remain in the original handler.
    var handler = new AuthSessionHandler(this.auth.getPlayerDao(), player, this.auth, info);
    var session = new RecoverySession(handler, () -> {
      if (info != null && player.isActive()) {
        player.sendMessage(Component.text("¿Olvidaste tu contraseña? Usa /recuperar", NamedTextColor.AQUA)
            .clickEvent(ClickEvent.runCommand("/recuperar")));
      }
    }, () -> this.show(player));

    this.auth.getAuthServer().spawnPlayer(player, session);
  }

  static void intercept(PreEvent event, Runnable spawn) {
    if (event.getResult() != TaskEvent.Result.NORMAL) {
      return;
    }
    // WAIT prevents LimboAuth from spawning a second session. Its own handler still authenticates the player.
    event.setResult(TaskEvent.Result.WAIT);
    try {
      spawn.run();
    } catch (RuntimeException ex) {
      event.cancel(Component.text("No se pudo iniciar la sesión. Vuelve a conectarte."));
      throw ex;
    }
  }

  private void show(Player player) {
    if (this.floodgate && Bedrock.detected(player) && Bedrock.recover(player, this.url)) {
      return;
    }
    player.sendMessage(Component.text("Recupera tu contraseña con Discord o correo. Abre ", NamedTextColor.GRAY)
        .append(Component.text(this.url, NamedTextColor.AQUA).clickEvent(ClickEvent.openUrl(this.url))));
  }
}
