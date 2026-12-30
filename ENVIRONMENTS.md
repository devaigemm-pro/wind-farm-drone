# Ambientes (local / producción)

Separación de configuración por ambiente para la base de datos Supabase.
Objetivo: desarrollar sin riesgo de romper producción.

## Resumen

| Ambiente   | Base de datos                          | Config                                  | Cómo se usa                         |
|------------|----------------------------------------|-----------------------------------------|-------------------------------------|
| **local**  | Supabase local (Docker, `supabase start`) | `.env.local`                            | `vite dev` / `vite preview` locales |
| **prod**   | Proyecto Supabase (`esphlzrzwmzeozjmyvqm`) | Vercel env vars + `.env.production.local` | deploy `vercel --prod`              |

## Cómo carga Vite los `.env`

En `vite dev` (modo `development`): `.env` → `.env.local` → `.env.development` → `.env.development.local`.
Por eso **`.env.local` es el que manda en desarrollo local**.

- `.env.local` → apunta a la base **local** (Docker). Valores los imprime `supabase start`.
- `.env.production.local` → valores de **producción** (para un build local contra prod puntual). No lo usa `vite dev`.
- **Producción (deploy)**: las env vars reales están en la configuración del proyecto en **Vercel**, no en un archivo commiteado. Todos los scopes de Vercel (Production / Preview / Development) apuntan a prod.

Todos los `.env*` están en `.gitignore` (no se commitean). La plantilla versionada es `.env.local.example`.

## Archivos

- `.env.local` — desarrollo local (→ Supabase local).
- `.env.production.local` — valores de prod (respaldo / build local contra prod). **Git-ignored.**
- `.env.local.bak-prod` — respaldo del `.env.local` original que apuntaba a prod. **Git-ignored.** Se puede borrar una vez validado el flujo local.
- `.env.local.example` — plantilla commiteada con la estructura de los ambientes (sin secretos).

## Estado de implementación (por fases)

- [x] **Fase 1 — Separar configs**: respaldo de prod en `.env.production.local`, plantilla de ambientes documentada, esta guía.
- [x] **Fase 2 — Supabase local**: Supabase local en Docker con el esquema real de prod (clonado por `db dump`), seed de datos de prueba, `.env.local` re-apuntado a `http://127.0.0.1:54331`.
- [ ] ~~**Fase 3 — Staging**~~: implementada y luego **retirada** (2026-10-31). Se eliminó el proyecto `wind_farm_staging` y los Preview deployments de Vercel volvieron a apuntar a prod. Si en el futuro se necesita staging, se puede recrear clonando el esquema de prod con `supabase db dump --linked` + `supabase/seed.sql`.

## Notas

- La base de prod pesa ~30 MB (trivial de replicar). Las ~4 GB de fotos viven en Storage y **no** se copian a dev; en local se usan pocas fotos de prueba (seed).
- Las tablas `repair_*` / `cleaning_*` / `hoist_*` las llena el app móvil vía RPCs que no están en las migraciones del repo; en local estarán vacías hasta seedear datos de prueba.

## APK Android (flavors `local` / `prod`)

La APK tiene dos flavors (`app/build.gradle.kts`):

| Flavor | Backend | applicationId | Nombre | Uso |
|--------|---------|---------------|--------|-----|
| `prod`  | Supabase prod | `com.coreinsight.drone` | CORE Insight Drone | Se libera a Firebase App Distribution |
| `local` | Supabase local | `com.coreinsight.drone.local` | CORE Insight (LOCAL) | Validación; se instala directo en el celular |

Ambos se instalan en el mismo celular sin pisarse (distinto `applicationId`, distinto cache Room). El flavor `local` permite HTTP en claro (`app/src/local/res/xml/network_security_config.xml`); `prod` sigue sin permitirlo.

### Configurar (una vez)
En `local.properties` (git-ignored):
```
localSupabaseUrl=http://<IP-LAN-del-Mac>:54331
localSupabaseAnonKey=<anon key que imprime `supabase start`>
```
Celular y Mac en la misma WiFi. IP del Mac: `ipconfig getifaddr en0`. Si el firewall de macOS pregunta, permitir conexiones entrantes a Docker.
Alternativa por USB: `adb reverse tcp:54331 tcp:54331` y `localSupabaseUrl=http://127.0.0.1:54331`.

### Flujo
```
cambio → ./gradlew assembleLocalRelease → instalar app-local-release.apk en el celular
       → validar contra BD local → aplicar migración a prod
       → ./gradlew appDistributionUploadProdRelease  (Firebase, solo prod)
```
- APK local: `app/build/outputs/apk/local/release/app-local-release.apk` (usa `assembleLocalDebug` si quieres modo simulador DJI).
- `VERSION_BUILD` solo sube en tareas `appDistributionUpload*`, así que las builds locales no gastan números de versión.
- Orden obligatorio: **migración en prod primero, luego APK prod**. Si no, la APK falla por columnas inexistentes.
- La BD local debe tener el esquema completo de prod, incluidas las RPCs `repair_*`/`cleaning_*`/`hoist_*` (no están en `supabase/migrations`), el bucket `inspection-photos` y un usuario de prueba.

### BD local para la APK (estado)
La APK local usa el mismo Supabase local de la web (contenedores `supabase_*_wind-blade-inspection`, API en `:54331`, Postgres en `:54332`). Ya tiene el esquema de prod, las RPCs y los datos de prueba (6 parques, 101 turbinas, 25 inspecciones, 54 reparaciones).
Se agregó para la APK:
- Bucket público `inspection-photos` con policies en `storage.objects` (leer público; insertar/actualizar/borrar para `authenticated`).
- Usuario de prueba `inspector@local.test` / `Local2026!` (admin, con acceso a los 6 parques vía `wind_farm_user`). El trigger `handle_new_user` no existe en local, así que los usuarios nuevos requieren insertar a mano `profiles`, `user_roles` y `wind_farm_user`.
- El Storage local está vacío: las fotos históricas de prod no se ven; las que se suban desde la APK local sí.

### Migración 010: finalizar limpieza / polipasto como technician
`campaign` solo permite UPDATE a inspector/supervisor/admin, así que un technician no podía pasar a "en progreso" ni finalizar limpieza/polipasto. `supabase/migrations/010_technician_campaign_status_rpc.sql` crea la RPC `set_field_campaign_status(p_campaign_id, p_status)` (SECURITY DEFINER): solo campañas `cleaning` / `hoist_certification`, solo sus estados `*_in_progress` / `*_done`, solo roles technician/inspector/supervisor/admin. La APK (limpieza y polipasto) la usa en vez del PATCH.
- **Aplicada en LOCAL. En PROD pendiente.** Orden obligatorio: aplicar 010 en prod ANTES de liberar la APK prod; si no, finalizar falla (404 de la RPC).

- **010 aplicada en PROD (2026-11-20)** y APK prod v1.0.29 (versionCode 29) liberada a Firebase App Distribution (grupo testers).
