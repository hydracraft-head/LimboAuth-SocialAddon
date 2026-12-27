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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.LimboSessionHandler;
import net.elytrium.limboapi.api.player.LimboPlayer;
import net.elytrium.limboauth.event.PreAuthorizationEvent;
import net.elytrium.limboauth.event.PreRegisterEvent;
import net.elytrium.limboauth.event.TaskEvent.Result;
import org.junit.jupiter.api.Test;

class RecoverySessionTest {
  @Test
  void handlesOnlyRecoveryAndThrottlesRepeats() {
    List<String> calls = new ArrayList<>();
    var original = new LimboSessionHandler() {
      @Override
      public void onSpawn(Limbo server, LimboPlayer player) {
        calls.add("spawn");
      }

      @Override
      public void onChat(String message) {
        calls.add(message);
      }

      @Override
      public void onGeneric(Object packet) {
        calls.add("packet");
      }

      @Override
      public void onDisconnect() {
        calls.add("disconnect");
      }
    };
    var session = new RecoverySession(original, () -> calls.add("hint"), () -> calls.add("link"));
    session.onSpawn(null, null);
    session.onChat("/RECUPERAR ");
    session.onChat("/recuperar");
    session.onChat("/recuperarOtra");
    session.onChat("/login test");
    session.onChat("/register test test");
    session.onChat("/totp 123456");
    session.onGeneric(new Object());
    session.onDisconnect();
    assertEquals(List.of("spawn", "hint", "link", "/recuperarOtra", "/login test", "/register test test",
        "/totp 123456", "packet", "disconnect"), calls);
  }

  @Test
  void onlyNormalEventsSpawnAndCannotStartTwice() {
    for (Result result : Result.values()) {
      var event = new PreAuthorizationEvent(e -> {}, result, null, null);
      List<String> calls = new ArrayList<>();
      RecoveryListener.intercept(event, () -> calls.add("spawn"));
      RecoveryListener.intercept(event, () -> calls.add("duplicate"));
      assertEquals(result == Result.NORMAL ? List.of("spawn") : List.of(), calls);
      assertEquals(result == Result.NORMAL ? Result.WAIT : result, event.getResult());
    }
  }

  @Test
  void failedSpawnCancelsRegistration() {
    var event = new PreRegisterEvent(e -> {}, Result.NORMAL, null);
    assertThrows(IllegalStateException.class, () -> RecoveryListener.intercept(event, () -> {
      throw new IllegalStateException();
    }));
    assertEquals(Result.CANCEL, event.getResult());
  }
}
