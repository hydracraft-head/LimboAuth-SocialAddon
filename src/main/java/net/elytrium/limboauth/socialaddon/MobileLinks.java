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

import java.security.SecureRandom;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

// Requests belong to the authenticated Floodgate identity, never to a connection or a nickname alone.
final class MobileLinks {
  record Owner(UUID uuid, String xuid, String name) {}

  record Request(Owner owner, String code, long expires) {}

  record Prompt(Request request, String id, String username, String nonce) {}

  record Email(String address, String code, long expires, int attempts) {}

  private final Clock clock;
  private final SecureRandom random = new SecureRandom();
  private final Map<Owner, Request> requests = new HashMap<>();
  private final Map<String, Request> codes = new HashMap<>();
  private final Map<String, Prompt> prompts = new HashMap<>();
  private final Map<Owner, Prompt> approvals = new HashMap<>();
  private final Map<Owner, Email> emails = new HashMap<>();
  private final Map<String, Long> cooldowns = new HashMap<>();

  MobileLinks(Clock clock) {
    this.clock = clock;
  }

  private String code() {
    return Integer.toString(10000000 + this.random.nextInt(90000000));
  }

  synchronized Request start(Owner owner) {
    if (this.pending(owner) != null) {
      return null;
    }
    Request current = this.requests.get(owner);
    if (current != null && current.expires > this.clock.millis()) {
      return current;
    }
    if (current != null) {
      this.drop(current);
    }
    String code;
    do {
      code = this.code();
    } while (this.codes.containsKey(code));
    Request request = new Request(owner, code, this.clock.millis() + 600000);
    this.requests.put(owner, request);
    this.codes.put(code, request);
    return request;
  }

  synchronized Prompt propose(String code, String id, String username) {
    long now = this.clock.millis();
    if (this.cooldowns.getOrDefault(id, 0L) > now || this.cooldowns.size() >= 10000) {
      return null;
    }
    this.cooldowns.put(id, now + 10000);
    Request request = this.codes.get(code);
    if (request == null || request.expires <= now || this.approvals.containsKey(request.owner)) {
      return null;
    }
    Prompt prompt = new Prompt(request, id, username, UUID.randomUUID().toString());
    this.prompts.put(prompt.nonce, prompt);
    return prompt;
  }

  synchronized Prompt answer(String nonce, String id, boolean accept) {
    Prompt prompt = this.prompts.get(nonce);
    if (prompt == null || !prompt.id.equals(id) || prompt.request.expires <= this.clock.millis()) {
      return null;
    }
    this.prompts.remove(nonce);
    Request request = prompt.request;
    if (!accept || !this.requests.remove(request.owner, request)) {
      return null;
    }
    this.codes.remove(request.code);
    this.approvals.put(request.owner, prompt);
    return prompt;
  }

  synchronized Prompt pending(Owner owner) {
    Prompt prompt = this.approvals.get(owner);
    return prompt != null && prompt.request.expires > this.clock.millis() ? prompt : null;
  }

  synchronized boolean consume(Owner owner, Prompt expected) {
    return expected != null && this.pending(owner) == expected && this.approvals.remove(owner, expected);
  }

  synchronized void drop(Request request) {
    this.requests.remove(request.owner, request);
    this.codes.remove(request.code, request);
    this.prompts.values().removeIf(p -> p.request == request);
  }

  synchronized Email email(Owner owner) {
    Email item = this.emails.get(owner);
    return item != null && item.expires > this.clock.millis() ? item : null;
  }

  synchronized Email issueEmail(Owner owner, String address) {
    Email item = new Email(address, this.code(), this.clock.millis() + 600000, 5);
    this.emails.put(owner, item);
    return item;
  }

  synchronized void clearEmail(Owner owner, Email item) {
    this.emails.remove(owner, item);
  }

  synchronized boolean verify(Owner owner, Email expected, String code) {
    Email item = this.email(owner);
    if (item == null || item != expected) {
      return false;
    }
    this.emails.remove(owner);
    if (item.code.equals(code)) {
      return true;
    }
    if (item.attempts > 1) {
      this.emails.put(owner, new Email(item.address, item.code, item.expires, item.attempts - 1));
    }
    return false;
  }

  synchronized void cancel(String name) {
    this.requests.values().stream().filter(r -> r.owner.name.equals(name)).toList().forEach(this::drop);
    this.approvals.keySet().removeIf(o -> o.name.equals(name));
    this.emails.keySet().removeIf(o -> o.name.equals(name));
  }

  synchronized void cleanup() {
    long now = this.clock.millis();
    this.requests.values().removeIf(r -> r.expires <= now);
    this.codes.values().removeIf(r -> r.expires <= now);
    this.prompts.values().removeIf(p -> p.request.expires <= now);
    this.approvals.values().removeIf(p -> p.request.expires <= now);
    this.emails.values().removeIf(e -> e.expires <= now);
    this.cooldowns.values().removeIf(expiry -> expiry <= now);
  }
}
