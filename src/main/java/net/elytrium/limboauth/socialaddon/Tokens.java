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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.HexFormat;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.dao.Dao;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.dao.DaoManager;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.support.ConnectionSource;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.table.DatabaseTable;
import net.elytrium.limboauth.thirdparty.com.j256.ormlite.table.TableUtils;

final class Tokens {
  enum Purpose {
    OAUTH_LINK, OAUTH_RESET, VERIFY, EMAIL_RESET, DISCORD_RESET, UNSUBSCRIBE
  }

  @DatabaseTable(tableName = "SOCIAL_TOKENS")
  public static class Ticket {
    @DatabaseField(id = true, columnName = "DIGEST")
    String digest;
    @DatabaseField(columnName = "ACCOUNT_NAME")
    String name;
    @DatabaseField(columnName = "PURPOSE")
    Purpose purpose;
    @DatabaseField(columnName = "DESTINATION")
    String destination;
    @DatabaseField(columnName = "EXPIRES_AT")
    long expires;
  }

  private final SecureRandom random = new SecureRandom();
  private final Dao<Ticket, String> dao;

  Tokens(ConnectionSource source) throws SQLException {
    TableUtils.createTableIfNotExists(source, Ticket.class);
    this.dao = DaoManager.createDao(source, Ticket.class);
  }

  static String digest(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  String issue(String name, Purpose purpose, String destination) throws SQLException {
    byte[] bytes = new byte[32];
    this.random.nextBytes(bytes);
    String secret = HexFormat.of().formatHex(bytes);
    Ticket ticket = new Ticket();
    ticket.digest = digest(secret);
    ticket.name = name;
    ticket.purpose = purpose;
    ticket.destination = destination;
    ticket.expires = System.currentTimeMillis() + (purpose == Purpose.UNSUBSCRIBE ? 15552000000L : 600000L);
    this.dao.create(ticket);
    return secret;
  }

  Ticket peek(String secret) throws SQLException {
    if (!secret.matches("[a-f0-9]{64}")) {
      return null;
    }
    Ticket ticket = this.dao.queryForId(digest(secret));
    return ticket != null && ticket.expires > System.currentTimeMillis() ? ticket : null;
  }

  boolean consume(Ticket ticket) throws SQLException {
    return ticket.expires > System.currentTimeMillis() && this.dao.deleteById(ticket.digest) == 1;
  }

  void revoke(String name) throws SQLException {
    var delete = this.dao.deleteBuilder();
    delete.where().eq("ACCOUNT_NAME", name);
    delete.delete();
  }

  void revokeRecovery(String name) throws SQLException {
    var delete = this.dao.deleteBuilder();
    delete.where().eq("ACCOUNT_NAME", name).and().in("PURPOSE", Purpose.EMAIL_RESET, Purpose.DISCORD_RESET, Purpose.OAUTH_RESET);
    delete.delete();
  }

  void cleanup() {
    try {
      var delete = this.dao.deleteBuilder();
      delete.where().le("EXPIRES_AT", System.currentTimeMillis());
      delete.delete();
    } catch (SQLException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
