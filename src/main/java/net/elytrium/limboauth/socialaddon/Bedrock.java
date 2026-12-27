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

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.sql.SQLException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import net.elytrium.limboauth.socialaddon.MobileLinks.Owner;
import net.kyori.adventure.text.Component;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

final class Bedrock {
  private final Addon addon;
  private final ProxyServer server;
  private final Accounts accounts;
  private final MobileLinks links;
  private final Mailer mail;
  private final Predicate<String> allow;
  private final boolean discord;

  Bedrock(Addon addon, ProxyServer server, Accounts accounts, MobileLinks links, Mailer mail, Predicate<String> allow, boolean discord) {
    this.addon = addon;
    this.server = server;
    this.accounts = accounts;
    this.links = links;
    this.mail = mail;
    this.allow = allow;
    this.discord = discord;
  }

  static boolean detected(Player player) {
    return FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId());
  }

  private static Owner owner(Player player) {
    if (!player.isActive() || player.getCurrentServer().isEmpty()) {
      return null;
    }
    var identity = FloodgateApi.getInstance().getPlayer(player.getUniqueId());
    if (identity == null || identity.getXuid() == null || identity.getXuid().isBlank()) {
      return null;
    }
    return new Owner(player.getUniqueId(), identity.getXuid(), player.getUsername().toLowerCase(Locale.ROOT));
  }

  private static void send(Player player, Form form) {
    if (player.isActive() && !FloodgateApi.getInstance().sendForm(player.getUniqueId(), form)) {
      player.sendMessage(Component.text("Abre el menú de nuevo con /vincular."));
    }
  }

  @FunctionalInterface
  private interface Action {
    void run() throws SQLException;
  }

  private void run(Player player, Owner owner, Action action) {
    this.server.getScheduler().buildTask(this.addon, () -> {
      if (owner.equals(owner(player))) {
        try {
          action.run();
        } catch (SQLException ex) {
          player.sendMessage(Component.text("No se pudo guardar la vinculación. Inténtalo de nuevo."));
        }
      }
    }).schedule();
  }

  void approved(MobileLinks.Prompt prompt) {
    this.server.getPlayer(prompt.request().owner().uuid()).ifPresent(this::resume);
  }

  void resume(Player player) {
    this.server.getScheduler().buildTask(this.addon, () -> {
      Owner owner = owner(player);
      if (owner != null && this.links.pending(owner) != null) {
        this.discord(player, owner);
      }
    }).delay(1, TimeUnit.SECONDS).schedule();
  }

  void open(Player player, String alias) throws SQLException {
    Owner owner = owner(player);
    if (owner == null) {
      return;
    }
    if ("email".equals(alias)) {
      this.email(player, owner);
    } else if ("newsletter".equals(alias)) {
      this.newsletter(player, owner);
    } else if (this.links.pending(owner) != null) {
      this.discord(player, owner);
    } else {
      var row = this.accounts.find(owner.name());
      String status = row != null && row.getDiscordID() != null ? "Desvincular Discord" : "Vincular Discord";
      String email = row != null && row.verifiedEmail() != null ? "Desvincular correo" : "Vincular correo";
      send(player, SimpleForm.builder().title("HydraCraft • Mi cuenta").content("Gestiona tus vinculaciones")
          .button(status).button(email).button("Newsletter").validResultHandler(response ->
              this.run(player, owner, () -> {
                switch (response.clickedButtonId()) {
                  case 0 -> {
                    if (row != null && row.getDiscordID() != null) {
                      this.unlink(player, owner, true, row.getDiscordID().toString());
                    } else {
                      this.discord(player, owner);
                    }
                  }
                  case 1 -> {
                    if (row != null && row.verifiedEmail() != null) {
                      this.unlink(player, owner, false, row.verifiedEmail());
                    } else {
                      this.email(player, owner);
                    }
                  }
                  case 2 -> this.newsletter(player, owner);
                  default -> { }
                }
              })).build());
    }
  }

  private void unlink(Player player, Owner owner, boolean isDiscord, String current) {
    String warning = isDiscord ? "Quitar Discord " + current : "Quitar " + current + " y cancelar la newsletter";
    send(player, SimpleForm.builder().title("Desvincular").content(warning + " ¿Continuar?")
        .button("Cancelar").button("Desvincular").validResultHandler(response -> {
          if (response.clickedButtonId() == 1) {
            this.run(player, owner, () -> {
              var row = this.accounts.find(owner.name());
              if (row != null && current.equals(isDiscord ? String.valueOf(row.getDiscordID()) : row.verifiedEmail())) {
                this.links.cancel(owner.name());
                this.accounts.unlink(owner.name(), isDiscord);
                player.sendMessage(Component.text("Vinculación eliminada."));
              }
            });
          }
        }).build());
  }

  private void discord(Player player, Owner owner) {
    var prompt = this.links.pending(owner);
    if (prompt != null) {
      String label = "@" + prompt.username() + " (" + prompt.id() + ")";
      send(player, SimpleForm.builder().title("Confirmar Discord").content("¿Es tu Discord?\n" + label + "\nSi no lo reconoces, cancela.")
          .button("Confirmar").button("Cancelar").validResultHandler(response -> this.run(player, owner, () -> {
            if (!this.links.consume(owner, prompt)) {
              player.sendMessage(Component.text("Solicitud caducada. Usa /vincular."));
            } else if (response.clickedButtonId() == 0) {
              this.save(player, owner, true, prompt.id());
            } else {
              player.sendMessage(Component.text("Vinculación cancelada."));
            }
          })).build());
      return;
    }
    this.run(player, owner, () -> {
      var row = this.accounts.find(owner.name());
      if (!this.discord || (row != null && row.getDiscordID() != null)) {
        player.sendMessage(Component.text(this.discord ? "Ya tienes Discord vinculado." : "Discord no está configurado."));
        return;
      }
      var request = this.links.start(owner);
      if (request == null) {
        this.discord(player, owner);
        return;
      }
      long seconds = Math.max(0, (request.expires() - System.currentTimeMillis()) / 1000);
      send(player, SimpleForm.builder().title("Vincular Discord")
          .content("En el Discord de HydraCraft usa\n§e/vincular codigo:" + request.code()
              + "§r\n\nConfirma allí y vuelve a Minecraft. Puedes desconectarte.\nTe quedan " + seconds + " s. No compartas el código.")
          .button("Cerrar").button("Anular código").validResultHandler(response -> {
            if (response.clickedButtonId() == 1) {
              this.links.drop(request);
            }
          }).build());
    });
  }

  private void save(Player player, Owner owner, boolean discord, String value) throws SQLException {
    boolean saved = this.accounts.link(owner.name(), discord, value);
    player.sendMessage(Component.text(saved ? "Cuenta vinculada correctamente." : "Ya existe una vinculación. Revisa los datos."));
  }

  private void email(Player player, Owner owner) throws SQLException {
    var row = this.accounts.find(owner.name());
    if (!this.mail.enabled() || (row != null && row.verifiedEmail() != null)) {
      player.sendMessage(Component.text(this.mail.enabled() ? "Ya tienes un correo verificado." : "Correo no disponible."));
      return;
    }
    var pending = this.links.email(owner);
    if (pending == null) {
      send(player, CustomForm.builder().title("Vincular correo").input("Tu correo electrónico", "correo@ejemplo.com")
          .validResultHandler(response -> this.run(player, owner, () ->
              this.sendCode(player, owner, response.asInput(0).trim().toLowerCase(Locale.ROOT)))).build());
    } else {
      send(player, CustomForm.builder().title("Verificar correo").input("Código enviado a " + pending.address(), "8 cifras")
          .toggle("Cancelar y cambiar el correo", false).validResultHandler(response -> this.run(player, owner, () -> {
            if (response.asToggle(1)) {
              this.links.clearEmail(owner, pending);
              this.email(player, owner);
            } else if (this.links.verify(owner, pending, response.asInput(0).trim())) {
              this.save(player, owner, false, pending.address());
            } else {
              player.sendMessage(Component.text("Código incorrecto o caducado. Usa /email para continuar."));
            }
          })).build());
    }
  }

  private void sendCode(Player player, Owner owner, String address) throws SQLException {
    if (!Mailer.valid(address) || !this.allow.test("verify:" + owner.name()) || !this.allow.test("mail:" + address)) {
      player.sendMessage(Component.text("Comprueba el correo y espera un minuto antes de repetir."));
      return;
    }
    var item = this.links.issueEmail(owner, address);
    try {
      this.mail.send(address, "Código de HydraCraft", "Tu código para " + owner.name() + " es " + item.code()
          + ". Caduca en 10 minutos. No lo compartas.");
    } catch (Exception ex) {
      this.links.clearEmail(owner, item);
      player.sendMessage(Component.text("No se pudo enviar el correo."));
      return;
    }
    if (owner.equals(owner(player))) {
      this.email(player, owner);
    }
  }

  private void newsletter(Player player, Owner owner) throws SQLException {
    var row = this.accounts.find(owner.name());
    if (row == null || row.verifiedEmail() == null) {
      player.sendMessage(Component.text("Verifica tu correo primero con /email."));
      return;
    }
    send(player, CustomForm.builder().title("Newsletter").toggle("Recibir novedades y ofertas por correo", row.subscribed())
        .validResultHandler(response -> this.run(player, owner, () -> {
          boolean ok = this.accounts.subscribe(owner.name(), response.asToggle(0));
          player.sendMessage(Component.text(ok ? "Preferencias guardadas." : "Verifica tu correo primero."));
        })).build());
  }
}
