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

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;

final class Mailer {
  private final String host = System.getenv("SOCIAL_SMTP_HOST");
  private final String from = System.getenv("SOCIAL_SMTP_FROM");
  private final String user = System.getenv("SOCIAL_SMTP_USER");
  private final String password = System.getenv("SOCIAL_SMTP_PASSWORD");

  boolean enabled() {
    return this.host != null && this.from != null && this.user != null && this.password != null;
  }

  static boolean valid(String email) {
    return email.length() <= 240 && email.matches("[a-z0-9._%+-]{1,64}@[a-z0-9.-]+[.][a-z]{2,63}");
  }

  void send(String to, String subject, String body) throws Exception {
    if (!this.enabled() || !valid(to)) {
      throw new IllegalArgumentException();
    }
    Properties props = new Properties();
    props.setProperty("mail.smtp.host", this.host);
    props.setProperty("mail.smtp.port", System.getenv().getOrDefault("SOCIAL_SMTP_PORT", "587"));
    props.setProperty("mail.smtp.auth", "true");
    props.setProperty("mail.smtp.starttls.enable", "true");
    props.setProperty("mail.smtp.starttls.required", "true");
    props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
    for (String key : new String[]{"connectiontimeout", "timeout", "writetimeout"}) {
      props.setProperty("mail.smtp." + key, "10000");
    }
    ClassLoader old = Thread.currentThread().getContextClassLoader();
    try {
      Thread.currentThread().setContextClassLoader(getClass().getClassLoader());
      Session session = Session.getInstance(props);
      MimeMessage message = new MimeMessage(session);
      message.setFrom(new InternetAddress(this.from, true));
      message.setRecipient(Message.RecipientType.TO, new InternetAddress(to, true));
      message.setSubject(subject, "UTF-8");
      message.setText(body, "UTF-8");
      Transport.send(message, this.user, this.password);
    } finally {
      Thread.currentThread().setContextClassLoader(old);
    }
  }
}
