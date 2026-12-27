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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

final class Discord {
  private static final String API = "https://discord.com/api/v10";
  private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private final String app = System.getenv("SOCIAL_DISCORD_ID");
  private final String secret = System.getenv("SOCIAL_DISCORD_SECRET");
  private final String redirect;

  record User(String id, String username) {}

  Discord(String origin) {
    this.redirect = URLEncoder.encode(origin + "/discord/callback", StandardCharsets.UTF_8);
  }

  boolean enabled() {
    return this.app != null && this.app.matches("[0-9]+") && this.secret != null && !this.secret.isBlank();
  }

  String authorize(String state) {
    return "https://discord.com/oauth2/authorize?response_type=code&scope=identify&client_id=" + this.app
        + "&redirect_uri=" + this.redirect + "&state=" + state;
  }

  User identify(String code) throws IOException, InterruptedException {
    String data = "client_id=" + this.app + "&client_secret=" + URLEncoder.encode(this.secret, StandardCharsets.UTF_8)
        + "&grant_type=authorization_code&redirect_uri=" + this.redirect + "&code=" + URLEncoder.encode(code, StandardCharsets.UTF_8);
    JsonObject result = this.request(HttpRequest.newBuilder(URI.create(API + "/oauth2/token"))
        .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(data)));
    JsonObject profile = this.request(HttpRequest.newBuilder(URI.create(API + "/users/@me"))
        .header("Authorization", "Bearer " + result.get("access_token").getAsString()));
    return new User(Long.toString(Long.parseLong(profile.get("id").getAsString())), profile.get("username").getAsString());
  }

  private JsonObject request(HttpRequest.Builder builder) throws IOException, InterruptedException {
    var response = this.client.send(builder.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != 200) {
      throw new IOException("Discord OAuth");
    }
    return JsonParser.parseString(response.body()).getAsJsonObject();
  }
}
