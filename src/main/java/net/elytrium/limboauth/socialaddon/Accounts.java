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

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import net.elytrium.limboauth.LimboAuth;
import net.elytrium.limboauth.Settings;
import net.elytrium.limboauth.event.ChangePasswordEvent;
import net.elytrium.limboauth.model.RegisteredPlayer;
import net.elytrium.limboauth.socialaddon.model.SocialPlayer;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.dao.Dao;
import net.kyori.adventure.text.Component;

final class Accounts {
  private final Dao<SocialPlayer, String> social;
  private final Tokens tokens;
  private final LimboAuth auth;

  Accounts(Dao<SocialPlayer, String> social, Tokens tokens, LimboAuth auth) {
    this.social = social;
    this.tokens = tokens;
    this.auth = auth;
  }

  SocialPlayer find(String name) throws SQLException {
    return this.social.queryForId(name);
  }

  boolean legacyLock(String name) throws SQLException {
    SocialPlayer row = this.find(name);
    return row != null && row.protectedByBot();
  }

  synchronized void passwordChanged(String name) throws SQLException {
    this.tokens.revokeRecovery(name);
  }

  synchronized void remove(String name) throws SQLException {
    this.tokens.revoke(name);
    this.social.deleteById(name);
  }

  synchronized boolean link(String name, boolean discord, String value) throws SQLException {
    String field = discord ? "DISCORD_ID" : "EMAIL";
    Object target = discord ? Long.valueOf(value) : value;
    if (!this.social.queryForEq(field, target).isEmpty()) {
      return false;
    }
    this.social.createIfNotExists(new SocialPlayer(name));
    var update = this.social.updateBuilder();
    update.where().eq("LOWERCASENICKNAME", name).and().isNull(field);
    update.updateColumnValue(field, target);
    update.updateColumnValue(discord ? "DISCORD_LINKED_AT" : "EMAIL_VERIFIED_AT", System.currentTimeMillis());
    if (!discord) {
      update.updateColumnValue("EMAIL_VERIFIED", true);
      update.updateColumnValue("NEWSLETTER_ENABLED", false);
    }
    return update.update() == 1;
  }

  synchronized void unlink(String name, boolean discord) throws SQLException {
    this.tokens.revoke(name);
    var update = this.social.updateBuilder();
    update.where().eq("LOWERCASENICKNAME", name);
    if (discord) {
      update.updateColumnValue("DISCORD_ID", null);
      update.updateColumnValue("DISCORD_LINKED_AT", null);
    } else {
      update.updateColumnValue("EMAIL", null);
      update.updateColumnValue("EMAIL_VERIFIED", false);
      update.updateColumnValue("EMAIL_VERIFIED_AT", null);
      update.updateColumnValue("NEWSLETTER_ENABLED", false);
      update.updateColumnValue("NEWSLETTER_CONSENT_AT", null);
    }
    update.update();
  }

  synchronized boolean subscribe(String name, boolean enabled) throws SQLException {
    SocialPlayer player = this.find(name);
    if (player == null || player.verifiedEmail() == null) {
      return false;
    }
    var update = this.social.updateBuilder();
    update.where().eq("LOWERCASENICKNAME", name).and().eq("EMAIL", player.verifiedEmail());
    update.updateColumnValue("NEWSLETTER_ENABLED", enabled);
    if (enabled) {
      update.updateColumnValue("NEWSLETTER_CONSENT_AT", System.currentTimeMillis());
    }
    return update.update() == 1;
  }

  List<SocialPlayer> subscribers() throws SQLException {
    return this.social.queryForEq("NEWSLETTER_ENABLED", true);
  }

  synchronized boolean reset(Tokens.Ticket ticket, String password) throws SQLException {
    if (ticket.purpose != Tokens.Purpose.EMAIL_RESET && ticket.purpose != Tokens.Purpose.DISCORD_RESET) {
      return false;
    }
    String name = ticket.name;
    SocialPlayer row = this.find(name);
    if (row == null || row.protectedByBot() || !ticket.destination.equals(ticket.purpose == Tokens.Purpose.EMAIL_RESET
        ? row.verifiedEmail() : String.valueOf(row.getDiscordID()))) {
      return false;
    }
    var dao = this.auth.getPlayerDao();
    RegisteredPlayer player = dao.queryForId(name);
    if (player == null || player.getHash() == null || player.getHash().isBlank()
        || this.auth.isPremiumInternal(name).getState() != LimboAuth.PremiumState.CRACKED) {
      return false;
    }
    var config = Settings.IMP.MAIN;
    if (password.length() < Math.max(10, config.MIN_PASSWORD_LENGTH)
        || password.getBytes(StandardCharsets.UTF_8).length > Math.min(71, config.MAX_PASSWORD_LENGTH)
        || password.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))
        || (config.CHECK_PASSWORD_STRENGTH && this.auth.getUnsafePasswords().contains(password)) || !this.tokens.consume(ticket)) {
      return false;
    }
    String oldHash = player.getHash();
    String hash = RegisteredPlayer.genHash(password);
    var update = dao.updateBuilder();
    update.where().eq(RegisteredPlayer.LOWERCASE_NICKNAME_FIELD, name).and().eq(RegisteredPlayer.HASH_FIELD, oldHash);
    update.updateColumnValue(RegisteredPlayer.HASH_FIELD, hash);
    if (update.update() != 1) {
      return false;
    }
    this.auth.removePlayerFromCacheLowercased(name);
    this.auth.getServer().getPlayer(name).ifPresent(p -> p.disconnect(Component.text("Contraseña actualizada. Vuelve a entrar.")));
    this.auth.getServer().getEventManager().fireAndForget(new ChangePasswordEvent(player, null, oldHash, password, hash));
    this.tokens.revokeRecovery(name);
    return true;
  }
}
