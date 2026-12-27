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

import java.util.concurrent.TimeUnit;
import net.elytrium.limboapi.api.Limbo;
import net.elytrium.limboapi.api.LimboSessionHandler;
import net.elytrium.limboapi.api.player.LimboPlayer;

// LimboAuth 1.1.14 handles chat directly, before Velocity command dispatch.
final class RecoverySession implements LimboSessionHandler {
  private final LimboSessionHandler auth;
  private final Runnable hint;
  private final Runnable recovery;
  private long lastRequest;
  private boolean requested;

  RecoverySession(LimboSessionHandler auth, Runnable hint, Runnable recovery) {
    this.auth = auth;
    this.hint = hint;
    this.recovery = recovery;
  }

  @Override
  public void onSpawn(Limbo server, LimboPlayer player) {
    this.auth.onSpawn(server, player);
    this.hint.run();
  }

  @Override
  public void onChat(String message) {
    if (!"/recuperar".equalsIgnoreCase(message.stripTrailing())) {
      this.auth.onChat(message);
      return;
    }
    long now = System.nanoTime();
    if (!this.requested || now - this.lastRequest >= TimeUnit.SECONDS.toNanos(3)) {
      this.requested = true;
      this.lastRequest = now;
      this.recovery.run();
    }
  }

  @Override
  public void onGeneric(Object packet) {
    this.auth.onGeneric(packet);
  }

  @Override
  public void onDisconnect() {
    this.auth.onDisconnect();
  }
}
