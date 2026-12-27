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

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.Consumer;

final class Interactions implements HttpHandler {
  static final String PATH = "/discord/interactions";
  private final String app;
  private final String guild;
  private final PublicKey key;
  private final MobileLinks links;
  private final Consumer<MobileLinks.Prompt> notifyPlayer;

  Interactions(String app, String guild, String publicKey, MobileLinks links, Consumer<MobileLinks.Prompt> notifyPlayer)
      throws GeneralSecurityException {
    if (app == null || !app.matches("[0-9]{1,20}") || guild == null || !guild.matches("[0-9]{1,20}")
        || publicKey == null || !publicKey.matches("[a-fA-F0-9]{64}")) {
      throw new IllegalArgumentException("Invalid Discord application, guild or public key");
    }
    this.app = app;
    this.guild = guild;
    this.links = links;
    this.notifyPlayer = notifyPlayer;
    byte[] encoded = HexFormat.of().parseHex("302a300506032b6570032100" + publicKey);
    this.key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
  }

  private boolean valid(String stamp, String signature, byte[] body) {
    if (stamp == null || !stamp.matches("[0-9]{10}") || signature == null || signature.length() != 128
        || Math.abs(Instant.now().getEpochSecond() - Long.parseLong(stamp)) > 300) {
      return false;
    }
    try {
      Signature verifier = Signature.getInstance("Ed25519");
      verifier.initVerify(this.key);
      verifier.update(stamp.getBytes(StandardCharsets.US_ASCII));
      verifier.update(body);
      return verifier.verify(HexFormat.of().parseHex(signature));
    } catch (GeneralSecurityException | IllegalArgumentException ignored) {
      return false;
    }
  }

  @Override
  public void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      if (!PATH.equals(exchange.getRequestURI().getPath()) || !"POST".equals(exchange.getRequestMethod())) {
        exchange.sendResponseHeaders(404, -1);
        return;
      }
      byte[] body = exchange.getRequestBody().readNBytes(65537);
      var headers = exchange.getRequestHeaders();
      if (body.length > 65536 || !this.valid(headers.getFirst("X-Signature-Timestamp"), headers.getFirst("X-Signature-Ed25519"), body)) {
        exchange.sendResponseHeaders(401, -1);
        return;
      }
      JsonObject result;
      try {
        result = this.dispatch(JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject());
      } catch (RuntimeException ignored) {
        exchange.sendResponseHeaders(400, -1);
        return;
      }
      byte[] response = result.toString().getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.getResponseHeaders().set("Cache-Control", "no-store");
      exchange.sendResponseHeaders(200, response.length);
      exchange.getResponseBody().write(response);
    }
  }

  private JsonObject dispatch(JsonObject event) {
    int type = event.get("type").getAsInt();
    if (type == 1) {
      JsonObject pong = new JsonObject();
      pong.addProperty("type", 1);
      return pong;
    }
    if (!this.app.equals(event.get("application_id").getAsString())
        || !event.has("guild_id") || !this.guild.equals(event.get("guild_id").getAsString())) {
      return reply(4, "Este comando solo funciona en el servidor autorizado.");
    }
    JsonObject user = event.getAsJsonObject("member").getAsJsonObject("user");
    String id = user.get("id").getAsString();
    JsonObject data = event.getAsJsonObject("data");
    if (type == 2 && "vincular".equals(data.get("name").getAsString())) {
      JsonObject option = data.getAsJsonArray("options").get(0).getAsJsonObject();
      String code = option.get("value").getAsString().trim();
      var prompt = this.links.propose(code, id, user.get("username").getAsString());
      if (prompt == null) {
        return reply(4, "Código no disponible. Revisa el código o espera unos segundos antes de repetir.");
      }
      String name = prompt.request().owner().name().replaceAll("[^a-zA-Z0-9._ -]", "?");
      final JsonObject result = reply(4, "¿Quieres vincular tu Discord con la cuenta de Minecraft `" + name + "`?");
      JsonObject row = new JsonObject();
      row.addProperty("type", 1);
      JsonArray buttons = new JsonArray();
      buttons.add(button("yes:" + prompt.nonce(), "Confirmar", 3));
      buttons.add(button("no:" + prompt.nonce(), "Cancelar", 4));
      row.add("components", buttons);
      result.getAsJsonObject("data").getAsJsonArray("components").add(row);
      return result;
    }
    if (type == 3) {
      String action = data.get("custom_id").getAsString();
      if (action.startsWith("no:")) {
        this.links.answer(action.substring(3), id, false);
        return reply(7, "Solicitud cancelada.");
      }
      if (action.startsWith("yes:")) {
        var prompt = this.links.answer(action.substring(4), id, true);
        if (prompt != null) {
          this.notifyPlayer.accept(prompt);
          return reply(7, "Vuelve a Minecraft y confirma tu Discord en el formulario. Puedes abrirlo con /vincular.");
        }
      }
    }
    return reply(4, "Solicitud no válida o caducada.");
  }

  private static JsonObject button(String id, String label, int style) {
    JsonObject button = new JsonObject();
    button.addProperty("type", 2);
    button.addProperty("custom_id", id);
    button.addProperty("label", label);
    button.addProperty("style", style);
    return button;
  }

  private static JsonObject reply(int type, String content) {
    JsonObject result = new JsonObject();
    result.addProperty("type", type);
    JsonObject data = new JsonObject();
    if (type == 4) {
      data.addProperty("flags", 64);
    }
    data.addProperty("content", content);
    data.add("components", new JsonArray());
    result.add("data", data);
    return result;
  }
}
