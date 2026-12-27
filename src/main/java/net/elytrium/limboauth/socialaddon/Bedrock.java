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
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

final class Bedrock {
  static boolean detected(Player player) {
    return FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId());
  }

  static boolean show(Player player, String origin, String code) {
    return FloodgateApi.getInstance().sendForm(player.getUniqueId(), CustomForm.builder()
        .title("Vincular cuenta")
        .label("Abre " + origin + " en tu navegador e introduce el código §e" + code
            + "§r. Caduca en 10 minutos. No lo compartas.")
        .input("O copia este enlace", "", origin + "/?link=" + code).build());
  }

  static boolean recover(Player player, String url) {
    return FloodgateApi.getInstance().sendForm(player.getUniqueId(), CustomForm.builder()
        .title("Recuperar contraseña")
        .label("Abre " + url + " en tu navegador y usa tu Discord o correo vinculado.")
        .input("Enlace de recuperación", "", url).build());
  }

  static void confirm(Player player, String label, Runnable action) {
    FloodgateApi.getInstance().sendForm(player.getUniqueId(), SimpleForm.builder()
        .title("Confirmar vinculación").content("¿Es tu cuenta? " + label + "\nSi no la reconoces, cancela.")
        .button("Confirmar").button("Cancelar").validResultHandler(response -> {
          if (response.clickedButtonId() == 0) {
            action.run();
          }
        }).build());
  }
}
