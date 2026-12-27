# Hydra Social para Velocity

Fork de [Elytrium/LimboAuth-SocialAddon](https://github.com/Elytrium/LimboAuth-SocialAddon) bajo AGPL-3.0. Permite vincular Discord y correo por separado, recuperar contraseñas locales y enviar newsletters a quienes hayan aceptado recibirlas. Discord usa OAuth2 con `identify`. No requiere bot, intents, acceso a miembros ni correo de Discord.

## Instalación

1. Compila con JDK 17 o 21 mediante `bash gradlew clean build`. Gradle comprueba los SHA-256 de los JAR oficiales de LimboAuth 1.1.14 y LimboAPI 1.1.26 usados al compilar. El JAR del addon queda en `build/libs/`.
2. Prueba en un proxy de desarrollo con ambas dependencias. Floodgate es opcional. Instala solo una versión de SocialAddon. Haz copia de la base antes de migrar.
3. En [Discord Developer Portal](https://discord.com/developers/applications), crea una aplicación y registra la redirección exacta `https://cuentas.example.org/discord/callback`. Sustituye el dominio de ejemplo en todos los pasos.
4. Configura las variables de entorno del proceso de Velocity. Guarda los secretos fuera del repositorio. Activa al menos uno de los dos canales.
5. Publica el puerto local detrás de un proxy HTTPS en un dominio dedicado. Conserva la cabecera Origin, desactiva el registro de parámetros y cuerpos, limita solicitudes por IP y configura tiempos de espera. Reinicia Velocity después de cambiar la configuración o la conexión a la base de LimboAuth.

| Variable | Valor |
| --- | --- |
| SOCIAL_URL | Origen público HTTPS sin barra final, por ejemplo `https://cuentas.example.org` |
| SOCIAL_PORT | Puerto de escucha en 127.0.0.1, por defecto 8765 |
| SOCIAL_DISCORD_ID | Application ID |
| SOCIAL_DISCORD_SECRET | OAuth2 client secret |
| SOCIAL_SMTP_HOST | Servidor de correo con STARTTLS obligatorio |
| SOCIAL_SMTP_PORT | 587 por defecto |
| SOCIAL_SMTP_USER, SOCIAL_SMTP_PASSWORD | Credenciales SMTP |
| SOCIAL_SMTP_FROM | Dirección remitente autorizada |

Ejemplo de Nginx dentro del servidor HTTPS. Define la zona en el bloque http mediante `limit_req_zone $binary_remote_addr zone=accounts:10m rate=2r/s;`.

```nginx
location / {
    access_log off;
    limit_req zone=accounts burst=12 nodelay;
    client_max_body_size 4k;
    proxy_set_header Host $host;
    proxy_pass http://127.0.0.1:8765;
}
```

## Jugadores

- Usa `/vincular` o `/email` una vez conectado al servidor de juego. Mantén la sesión abierta. El enlace privado caduca en diez minutos. Java permite abrirlo desde el chat. Floodgate muestra la dirección en un campo y un código para otro dispositivo. Bedrock no ofrece apertura directa del navegador desde el formulario estándar.
- Autoriza Discord o verifica el correo recibido. Comprueba en Minecraft el usuario de Discord e ID o el correo completo y confirma solo si los reconoces. Cada destino puede pertenecer a un único nick dentro de una instancia.
- Usa `/desvincular discord confirmar` o `/desvincular email confirmar`. Quitar el correo también cancela las newsletters. Quitar Discord conserva el correo.
- Escribe `/recuperar` sin argumentos dentro del limbo de login o registro. Java muestra un enlace clicable y Floodgate ofrece un formulario con la URL para copiarla. También puedes visitar `/recuperar` en el dominio web. El comando requiere `SOCIAL_URL` y el portal activo. No envía correos automáticamente ni cambia el tiempo disponible para iniciar sesión. Introduce el nick y el correo verificado o autoriza el mismo ID de Discord. Al cambiar la contraseña se invalida la caché y se desconecta al jugador. El flujo conserva el 2FA de LimboAuth. Las cuentas sin contraseña local se recuperan con su proveedor original.
- `/newsletter` consulta el estado. `/newsletter alta` acepta novedades y ofertas por email. `/newsletter baja` cancela sin perder la recuperación. Verificar el correo no implica suscribirse.

## Campañas

Crea `plugins/limboauth-social-addon/newsletter.txt` en UTF-8. La primera línea es el asunto y el resto es texto plano. Desde la consola de Velocity, `socialnews enviar confirmar` envía una copia individual por suscriptor a un máximo aproximado de dos por segundo. Cada envío incluye un enlace de baja con confirmación, válido durante 180 días. La consola informa de los totales. No repitas el comando a ciegas si se interrumpe el proceso, ya que cada ejecución empieza desde el principio.

## Datos y migración

- El addon conserva la clave histórica `SOCIAL.LOWERCASENICKNAME`. Los cambios de nick y la reutilización de nombres requieren revisar o migrar la vinculación antes de reasignar una cuenta. Despliega en un solo proxy. Las confirmaciones en curso están ligadas a la sesión en memoria.
- Añade `EMAIL`, `EMAIL_VERIFIED`, `EMAIL_VERIFIED_AT`, `NEWSLETTER_ENABLED`, `NEWSLETTER_CONSENT_AT` y `DISCORD_LINKED_AT`. Las fechas se guardan en milisegundos Unix. `SOCIAL_TOKENS` almacena resúmenes SHA-256 de los tokens, finalidad, destino y caducidad. Protege esta base porque contiene datos personales. No se eliminan columnas antiguas.
- `legacy/` conserva fuentes históricas de referencia, fuera de la compilación. No se incluyen los botones del bot, gestión de roles, 2FA social ni notificaciones del bot. Antes de migrar, revisa `BLOCKED` y `TOTP_ENABLED`. Las cuentas con esas protecciones heredadas quedan bloqueadas hasta revisión. Si la comprobación de bloqueo falla, el addon deniega el acceso. Prueba antes en un entorno aislado.
- Comprueba en desarrollo los flujos de Java, premium, Floodgate, SMTP, OAuth2 y la recuperación con tu configuración real. Las pruebas automatizadas usan SQLite y HTTP local, sin contactar con Discord ni enviar correos.
