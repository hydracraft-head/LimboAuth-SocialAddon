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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.velocitypowered.api.proxy.Player;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.elytrium.limboauth.socialaddon.Tokens.Purpose;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.slf4j.Logger;

final class Portal implements AutoCloseable {
  private record Link(Player player, String code, long expires) {}

  private record Pending(Link link, String challenge, boolean discord, String value) {}

  private final Map<String, Link> links = new ConcurrentHashMap<>();
  private final Map<String, Pending> pending = new ConcurrentHashMap<>();
  private final Map<String, Long> limits = new ConcurrentHashMap<>();
  private final SecureRandom random = new SecureRandom();
  private final String origin;
  private final Accounts accounts;
  private final Tokens tokens;
  private final Discord discord;
  private final MobileLinks mobile = new MobileLinks(java.time.Clock.systemUTC());
  private Bedrock forms;
  private boolean interactions;
  private final Mailer mail = new Mailer();
  private final Logger log;
  private final HttpServer server;
  private final ExecutorService workers = new ThreadPoolExecutor(4, 8, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64));
  private final ExecutorService delivery = Executors.newSingleThreadExecutor();
  private final AtomicBoolean sending = new AtomicBoolean();
  private static final String INVALID = "Solicitud no válida o caducada. Vuelve a empezar.";
  private static final String SENT = "Si los datos son correctos, recibirás un correo en unos minutos.";

  Portal(String origin, Accounts accounts, Tokens tokens, Logger log) throws IOException {
    this(origin, accounts, tokens, log, Integer.parseInt(System.getenv().getOrDefault("SOCIAL_PORT", "8765")));
  }

  int port() {
    return this.server.getAddress().getPort();
  }

  Portal(String origin, Accounts accounts, Tokens tokens, Logger log, int port) throws IOException {
    this.origin = origin;
    this.accounts = accounts;
    this.tokens = tokens;
    this.discord = new Discord(origin);
    this.log = log;
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
    this.server.createContext("/", this::handle);
    this.server.setExecutor(this.workers);
    this.server.start();
  }

  void enableBedrock(Addon addon, com.velocitypowered.api.proxy.ProxyServer proxy) {
    String guild = System.getenv("SOCIAL_DISCORD_GUILD_ID");
    String key = System.getenv("SOCIAL_DISCORD_PUBLIC_KEY");
    try {
      var endpoint = new Interactions(System.getenv("SOCIAL_DISCORD_ID"), guild, key, this.mobile, prompt -> this.forms.approved(prompt));
      this.forms = new Bedrock(addon, proxy, this.accounts, this.mobile, this.mail, this::allow, true);
      this.server.createContext(Interactions.PATH, endpoint);
      this.interactions = true;
    } catch (IllegalArgumentException | java.security.GeneralSecurityException ex) {
      this.forms = new Bedrock(addon, proxy, this.accounts, this.mobile, this.mail, this::allow, false);
      this.log.warn("Discord Bedrock desactivado. Revisa SOCIAL_DISCORD_ID, SOCIAL_DISCORD_GUILD_ID y SOCIAL_DISCORD_PUBLIC_KEY.");
    }
  }

  void registerDiscord() {
    if (!this.interactions || !this.discord.enabled()) {
      this.log.warn("Configura Floodgate y los datos de la app de Discord primero.");
      return;
    }
    this.workers.execute(() -> {
      try {
        this.discord.register(System.getenv("SOCIAL_DISCORD_GUILD_ID"));
        this.log.info("Comando /vincular registrado en Discord.");
      } catch (IOException ex) {
        this.log.warn("Error registrando /vincular en Discord ({})", ex.getMessage());
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
      }
    });
  }

  void resume(Player player) {
    if (this.forms != null && Bedrock.detected(player)) {
      this.forms.resume(player);
    }
  }

  private String randomCode(int size) {
    byte[] bytes = new byte[size];
    this.random.nextBytes(bytes);
    return HexFormat.of().formatHex(bytes);
  }

  private static String name(Player player) {
    return player.getUsername().toLowerCase(Locale.ROOT);
  }

  void command(Player player, String alias, String[] args, boolean floodgate) throws Exception {
    String name = name(player);
    String arg = String.join(" ", args).toLowerCase(Locale.ROOT);
    if (floodgate && Bedrock.detected(player) && !"desvincular".equals(alias) && (!"newsletter".equals(alias) || arg.isEmpty())) {
      this.forms.open(player, alias);
      return;
    }
    if ("newsletter".equals(alias)) {
      if (!arg.equals("alta") && !arg.equals("baja")) {
        var row = this.accounts.find(name);
        player.sendMessage(Component.text((row != null && row.subscribed() ? "Suscripción activa." : "Sin suscripción.")
            + " /newsletter alta para recibir novedades y ofertas por email o /newsletter baja para cancelar."));
      } else {
        player.sendMessage(Component.text(this.accounts.subscribe(name, arg.equals("alta"))
            ? "Newsletter actualizada." : "Verifica tu correo primero con /email."));
      }
      return;
    }
    if ("desvincular".equals(alias)) {
      if (arg.equals("discord confirmar") || arg.equals("email confirmar")) {
        this.cancel(name);
        this.accounts.unlink(name, arg.startsWith("discord"));
        player.sendMessage(Component.text("Vinculación eliminada."));
      } else {
        player.sendMessage(Component.text("Perderás ese método de recuperación. Usa /desvincular discord confirmar o /desvincular email confirmar."));
      }
      return;
    }
    if (arg.startsWith("confirmar ")) {
      this.confirm(player, arg.substring(10));
      return;
    }
    String code = this.randomCode(6);
    this.cancel(name);
    this.links.put(name, new Link(player, code, System.currentTimeMillis() + 600000));
    player.sendMessage(Component.text("Vincular Discord o email • " + this.origin + " • Código privado " + code)
        .clickEvent(ClickEvent.openUrl(this.origin + "/?link=" + code)));
  }

  private synchronized void confirm(Player player, String challenge) {
    String name = name(player);
    Pending item = this.pending.get(name);
    if (item == null || item.link.player != player || !item.challenge.equals(challenge)
        || this.active(name, item.link.code) == null || !this.pending.remove(name, item)) {
      player.sendMessage(Component.text(INVALID));
      return;
    }
    this.links.remove(name, item.link);
    try {
      boolean ok = this.accounts.link(name, item.discord, item.value);
      player.sendMessage(Component.text(ok ? "Cuenta vinculada. Usa /newsletter alta si deseas recibir novedades."
          : "Ya existe una vinculación. Comprueba los datos."));
    } catch (Exception ex) {
      player.sendMessage(Component.text("No se pudo vincular la cuenta."));
      this.log.error("Error guardando la vinculación ({})", ex.getClass().getSimpleName());
    }
  }

  private Link active(String name, String code) {
    Link link = this.links.get(name);
    return link != null && link.code.equals(code) && link.expires > System.currentTimeMillis()
        && link.player.isActive() && link.player.getCurrentServer().isPresent() ? link : null;
  }

  private String propose(String name, String code, boolean isDiscord, String value, String label) {
    Link link = this.active(name, code);
    if (link == null) {
      return INVALID;
    }
    String challenge = this.randomCode(5);
    Pending item = new Pending(link, challenge, isDiscord, value);
    this.pending.put(name, item);
    String command = "/vincular confirmar " + challenge;
    link.player.sendMessage(Component.text("Confirma solo si es tu cuenta • " + label + " • " + command)
        .clickEvent(ClickEvent.runCommand(command)));
    return "Vuelve a Minecraft y confirma los datos de la cuenta para terminar.";
  }

  void leave(Player player) {
    String name = name(player);
    Link link = this.links.get(name);
    if (link != null && link.player == player && this.links.remove(name, link)) {
      this.pending.remove(name);
    }
  }

  void cancel(String name) {
    this.mobile.cancel(name);
    this.links.remove(name);
    this.pending.remove(name);
  }

  void cleanup() {
    this.mobile.cleanup();
    long now = System.currentTimeMillis();
    this.links.values().removeIf(link -> link.expires <= now);
    this.pending.values().removeIf(item -> item.link.expires <= now);
    this.limits.values().removeIf(expiry -> expiry <= now);
  }

  private synchronized boolean allow(String key) {
    long now = System.currentTimeMillis();
    if (this.limits.size() >= 10000 || this.limits.getOrDefault(key, 0L) > now) {
      return false;
    }
    this.limits.put(key, now + 60000);
    return true;
  }

  private static Map<String, String> parse(String data) {
    Map<String, String> result = new HashMap<>();
    if (data != null && data.length() <= 4096) {
      for (String pair : data.split("&")) {
        String[] parts = pair.split("=", 2);
        if (parts.length == 2) {
          result.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
      }
    }
    return result;
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      var headers = exchange.getResponseHeaders();
      headers.set("Content-Type", "text/html; charset=utf-8");
      headers.set("Cache-Control", "no-store");
      headers.set("Referrer-Policy", "no-referrer");
      headers.set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'self' https://discord.com");
      String result;
      try {
        result = this.route(exchange);
      } catch (Exception ex) {
        this.log.warn("Solicitud rechazada ({})", ex.getClass().getSimpleName());
        result = INVALID;
      }
      if (result == null) {
        exchange.sendResponseHeaders(303, -1);
        return;
      }
      String html = """
          <!doctype html><html lang="es"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
          <title>HydraCraft · Cuentas</title><style>
          body{background:#0b1521;color:#eef6ff;font:17px/1.5 system-ui;margin:9vh auto;padding:1em;max-width:28rem}
          form{margin:1em 0;padding:1.3em;background:#14283a;border-radius:16px}
          button,input{box-sizing:border-box;width:100%;margin:.5em 0;padding:.8em;border:none;border-radius:8px;font:inherit}

          a{color:#65dfdd}button{background:#65dfdd;color:#092332;font-weight:bold;cursor:pointer}
          h1{font-size:1.7em}footer{margin-top:3em;font-size:.8em}</style>
          <h1>HydraCraft</h1>
          """ + result + "<footer><a href='/'>Inicio</a> · <a href='https://github.com/hydracraft-head/LimboAuth-SocialAddon'>Código fuente</a></footer></html>";
      byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
    }
  }

  private static String form(String path, String fields, String action) {
    return "<form method=post action='/" + path + "'>" + fields + "<button>" + action + "</button></form>";
  }

  private static String hidden(String key, String value) {
    return "<input type=hidden name='" + key + "' value='" + value + "'>";
  }

  private String route(HttpExchange x) throws Exception {
    String path = x.getRequestURI().getPath();
    var query = parse(x.getRequestURI().getRawQuery());
    if ("GET".equals(x.getRequestMethod())) {
      return switch (path) {
        case "/" -> {
          String code = query.getOrDefault("link", "");
          if (!code.matches("[0-9a-f]{12}")) {
            code = "";
          }
          yield form("link", "Código de /vincular<input name=link required value='" + code + "'>", "Vincular cuenta")
              + "<a href='/recuperar'>He olvidado mi contraseña</a>";
        }
        case "/recuperar" -> this.recovery();
        case "/discord/callback" -> this.callback(x, query);
        case "/token" -> this.ticketForm(query.getOrDefault("t", ""));
        default -> INVALID;
      };
    }
    if (!"POST".equals(x.getRequestMethod()) || !this.origin.equals(x.getRequestHeaders().getFirst("Origin"))) {
      return INVALID;
    }
    var data = parse(new String(x.getRequestBody().readNBytes(4097), StandardCharsets.UTF_8));
    String code = data.getOrDefault("link", "").trim().toLowerCase(Locale.ROOT);
    String name = data.getOrDefault("name", "").trim().toLowerCase(Locale.ROOT);
    String email = data.getOrDefault("email", "").trim().toLowerCase(Locale.ROOT);
    if (path.equals("/ticket")) {
      return this.redeem(data);
    }
    if (path.equals("/recover")) {
      if (!name.matches("[a-z0-9_]{1,16}") || !this.allow("discord".equals(data.get("method")) ? "dc:" + name : "mailreset:" + name)) {
        return SENT;
      }
      if ("discord".equals(data.get("method"))) {
        return this.redirect(x, name, null);
      }
      if (this.mail.enabled() && Mailer.valid(email)) {
        this.queueRecovery(name, email);
      }
      return SENT;
    }
    String account = this.links.entrySet().stream().filter(e -> e.getValue().code.equals(code))
        .map(Map.Entry::getKey).findFirst().orElse("");
    if (this.active(account, code) == null) {
      return INVALID;
    }
    String fields = hidden("link", code);
    return switch (path) {
      case "/link" -> "Vincular a <strong>" + escape(account) + "</strong>. Continúa solo si es tu personaje."
          + (this.discord.enabled() ? form("discord", fields, "Autorizar Discord") : "")
          + (this.mail.enabled() ? form("email", fields + "Correo<input type=email name=email required>", "Verificar correo") : "");
      case "/discord" -> this.redirect(x, account, code);
      case "/email" -> {
        if (!this.mail.enabled() || !Mailer.valid(email) || !this.allow("verify:" + account) || !this.allow("mail:" + email)) {
          yield "Revisa el correo o espera un minuto antes de volver a intentarlo.";
        }
        String token = this.tokens.issue(account, Purpose.VERIFY, code + ":" + email);
        this.mail.send(email, "Confirma tu correo de HydraCraft", "Vincula solo si eres " + account + ". Caduca en 10 minutos.\n" + this.url(token));
        yield "Revisa tu correo y mantén Minecraft conectado.";
      }
      default -> INVALID;
    };
  }

  private static String escape(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;").replace("\"", "&quot;");
  }

  private String url(String secret) {
    return this.origin + "/token?t=" + secret;
  }

  private String recovery() {
    String name = "Nick de Minecraft<input name=name required maxlength=64>";
    return "<h2>Recuperar contraseña local</h2>"
        + (this.mail.enabled() ? form("recover", name + "Correo vinculado<input type=email name=email required>", "Enviar enlace") : "")
        + (this.discord.enabled() ? form("recover", name + hidden("method", "discord"), "Entrar con Discord") : "");
  }

  private void queueRecovery(String name, String email) {
    this.workers.execute(() -> {
      try {
        var row = this.accounts.find(name);
        if (row != null && email.equals(row.verifiedEmail()) && this.allow("mail:" + email)) {
          String token = this.tokens.issue(name, Purpose.EMAIL_RESET, email);
          this.mail.send(email, "Recuperación de HydraCraft", "Para cambiar tu contraseña usa este enlace en 10 minutos.\n"
              + this.url(token) + "\nSi no lo solicitaste, ignora el mensaje.");
        }
      } catch (Exception ex) {
        this.log.warn("No se pudo enviar un correo de recuperación.");
      }
    });
  }

  private String redirect(HttpExchange x, String name, String link) throws Exception {
    if (!this.discord.enabled() || (link != null && !this.allow("oauth:" + link))) {
      return INVALID;
    }
    String state = this.tokens.issue(name, link == null ? Purpose.OAUTH_RESET : Purpose.OAUTH_LINK, link);
    x.getResponseHeaders().add("Set-Cookie", "__Host-hydra=" + Tokens.digest(state)
        + "; Secure; HttpOnly; SameSite=Lax; Path=/; Max-Age=600");
    x.getResponseHeaders().set("Location", this.discord.authorize(state));
    return null;
  }

  private String callback(HttpExchange x, Map<String, String> query) throws Exception {
    String state = query.getOrDefault("state", "");
    String cookie = x.getRequestHeaders().getFirst("Cookie");
    if (cookie == null || !Arrays.asList(cookie.split("; *")).contains("__Host-hydra=" + Tokens.digest(state))) {
      return INVALID;
    }
    var ticket = this.tokens.peek(state);
    if (ticket == null || (ticket.purpose != Purpose.OAUTH_LINK && ticket.purpose != Purpose.OAUTH_RESET)
        || !this.tokens.consume(ticket) || !query.containsKey("code")) {
      return INVALID;
    }
    Discord.User user = this.discord.identify(query.get("code"));
    if (ticket.purpose == Purpose.OAUTH_LINK) {
      return this.propose(ticket.name, ticket.destination, true, user.id(), "Discord @" + user.username() + " (" + user.id() + ")");
    }
    var row = this.accounts.find(ticket.name);
    if (row == null || !user.id().equals(String.valueOf(row.getDiscordID()))) {
      return INVALID;
    }
    return this.ticketForm(this.tokens.issue(ticket.name, Purpose.DISCORD_RESET, user.id()));
  }

  private String ticketForm(String secret) throws Exception {
    var ticket = this.tokens.peek(secret);
    if (ticket == null) {
      return INVALID;
    }
    String fields = hidden("t", secret);
    return switch (ticket.purpose) {
      case VERIFY -> form("ticket", fields, "Verificar correo para " + escape(ticket.name));
      case UNSUBSCRIBE -> form("ticket", fields, "Cancelar suscripción");
      case EMAIL_RESET, DISCORD_RESET -> form("ticket", fields
          + "Nueva contraseña para " + escape(ticket.name)
          + "<input type=password name=password autocomplete=new-password minlength=10 maxlength=71 required>"
          + "Repite la contraseña<input type=password name=repeat autocomplete=new-password required>", "Guardar contraseña");
      default -> INVALID;
    };
  }

  private String redeem(Map<String, String> data) throws Exception {
    var ticket = this.tokens.peek(data.getOrDefault("t", ""));
    if (ticket == null) {
      return INVALID;
    }
    switch (ticket.purpose) {
      case EMAIL_RESET, DISCORD_RESET:
        String password = data.getOrDefault("password", "");
        return password.equals(data.get("repeat")) && this.accounts.reset(ticket, password)
            ? "Contraseña actualizada. Vuelve a entrar en Minecraft."
            : "No se pudo cambiar. Usa una contraseña segura sin espacios de 10 a 71 caracteres. Solo para cuentas locales.";
      case VERIFY:
        if (this.tokens.consume(ticket)) {
          String[] parts = ticket.destination.split(":", 2);
          return this.propose(ticket.name, parts[0], false, parts[1], "Email " + parts[1]);
        }
        break;
      case UNSUBSCRIBE:
        var row = this.accounts.find(ticket.name);
        if (row != null && ticket.destination.equals(row.verifiedEmail()) && this.tokens.consume(ticket)
            && this.accounts.subscribe(ticket.name, false)) {
          return "Suscripción cancelada. Tu email sigue disponible para recuperar tu cuenta.";
        }
        break;
      default:
        break;
    }
    return INVALID;
  }

  void campaign(Path directory, String[] args) {
    if (!this.mail.enabled() || !Arrays.equals(args, new String[]{"enviar", "confirmar"}) || !this.sending.compareAndSet(false, true)) {
      this.log.info("Configura SMTP y newsletter.txt. Para enviar una vez usa socialnews enviar confirmar.");
      return;
    }
    this.delivery.execute(() -> {
      int sent = 0;
      int failed = 0;
      try {
        String content = Files.readString(directory.resolve("newsletter.txt"));
        String[] parts = content.split("\\R", 2);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
          this.log.warn("Falta asunto o cuerpo de la newsletter.");
          return;
        }
        for (var candidate : this.accounts.subscribers()) {
          String name = candidate.getLowercaseNickname();
          var row = this.accounts.find(name);
          if (row == null || !row.subscribed()) {
            continue;
          }
          String address = row.verifiedEmail();
          String unsubscribe = this.tokens.issue(name, Purpose.UNSUBSCRIBE, address);
          try {
            this.mail.send(address, parts[0], parts[1] + "\n\nCancelar suscripción: " + this.url(unsubscribe));
            sent++;
          } catch (Exception ex) {
            failed++;
          }
          Thread.sleep(500);
        }
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
      } catch (Exception ex) {
        this.log.warn("Campaña interrumpida ({})", ex.getClass().getSimpleName());
      } finally {
        this.sending.set(false);
        this.log.info("Newsletter: {} enviados, {} fallidos", sent, failed);
      }
    });
  }

  @Override
  public void close() {
    this.server.stop(0);
    this.workers.shutdownNow();
    this.delivery.shutdownNow();
  }
}
