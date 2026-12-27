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

package net.elytrium.limboauth.socialaddon.model;

import net.elytrium.limboauth.thirdparty.com.j256.ormlite.table.DatabaseTable;

@SuppressWarnings("unused")
@DatabaseTable(tableName = SocialPlayer.TABLE_NAME)
public class SocialPlayer {
  public static final String TABLE_NAME = "SOCIAL";
  public static final String LOWERCASE_NICKNAME_FIELD = "LOWERCASENICKNAME";
  public static final String DISCORD_DB_FIELD = "DISCORD_ID";
  public static final String BLOCKED_FIELD = "BLOCKED";
  public static final String TOTP_ENABLED_FIELD = "TOTP_ENABLED";
  public static final String NOTIFY_ENABLED_FIELD = "NOTIFY_ENABLED";

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(id = true, columnName = LOWERCASE_NICKNAME_FIELD)
  private String lowercaseNickname;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = DISCORD_DB_FIELD)
  private Long discordID;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = BLOCKED_FIELD)
  private Boolean blocked = false;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = TOTP_ENABLED_FIELD)
  private Boolean totpEnabled = false;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = NOTIFY_ENABLED_FIELD)
  private Boolean notifyEnabled = false;

  public SocialPlayer(String lowercaseNickname) {
    this.lowercaseNickname = lowercaseNickname;
  }

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = "EMAIL")
  private String email;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = "EMAIL_VERIFIED")
  private Boolean emailVerified;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = "EMAIL_VERIFIED_AT")
  private Long emailVerifiedAt;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = "NEWSLETTER_ENABLED")
  private Boolean newsletterEnabled;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = "NEWSLETTER_CONSENT_AT")
  private Long newsletterConsentAt;

  @net.elytrium.limboauth.thirdparty.com.j256.ormlite.field.DatabaseField(columnName = "DISCORD_LINKED_AT")
  private Long discordLinkedAt;

  public String verifiedEmail() {
    return Boolean.TRUE.equals(this.emailVerified) ? this.email : null;
  }

  public boolean subscribed() {
    return this.verifiedEmail() != null && Boolean.TRUE.equals(this.newsletterEnabled);
  }

  public SocialPlayer() {

  }

  public String getLowercaseNickname() {
    return this.lowercaseNickname;
  }

  public Long getDiscordID() {
    return this.discordID;
  }

  public boolean protectedByBot() {
    return Boolean.TRUE.equals(this.blocked) || Boolean.TRUE.equals(this.totpEnabled);
  }
}
