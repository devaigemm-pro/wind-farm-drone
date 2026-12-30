# Auditoría técnica – CoreInsight Drone (Android)

Fecha: 2026-12-25. Alcance: `app/` (Kotlin, ~21k líneas, 166 archivos), `supabase/migrations`, build, seguridad, tests, CI.

## Fuentes contrastadas
1. Android – Guide to app architecture (developer.android.com/topic/architecture): SSOT, UDF, capas UI/Data/Domain.
2. Android – Room: migrar versiones (developer.android.com/training/data-storage/room/migrating-db-versions): `fallbackToDestructiveMigration` borra TODOS los datos; usar migraciones + `MigrationTestHelper`.
3. OWASP MASVS (mas.owasp.org/MASVS): STORAGE, AUTH, NETWORK, CODE, RESILIENCE.
4. Supabase – Production checklist (supabase.com/docs/guides/deployment/going-into-prod): RLS, índices, backups/PITR, deploy de migraciones por pipeline, branching.

## Lo que está bien
- Hilt + capas data/domain/ui, repositorios con interfaz, ViewModels con `StateFlow`.
- Tokens en `EncryptedSharedPreferences`; cleartext deshabilitado en `main` (solo `local` lo permite).
- Retry con backoff, `WorkManager` como red de seguridad offline, `callTimeout`.
- RLS habilitado en tablas de inspección/reparación; RPC `SECURITY DEFINER` con `REVOKE ... FROM anon`.
- Esquemas Room exportados (`app/schemas`), `minify` en release, logging BODY solo en debug.
- Login offline con PBKDF2 + salt.

## Hallazgos (por prioridad)

### P0 – riesgo de pérdida de datos / seguridad
| # | Hallazgo | Evidencia | Contraste | Acción |
|---|----------|-----------|-----------|--------|
| 1 | Cada subida de `versionCode` **borra las colas de sync** (fotos capturadas sin subir). En terreno, actualizar la app = perder fotos de inspección/reparación. | `SyncPurgeOnUpgrade.kt` | Room docs, Architecture (SSOT offline: la BD local es la fuente de verdad) | Eliminar la purga. Reemplazar por migraciones reales y reconciliación de cola (reintentar, no borrar). |
| 2 | `fallbackToDestructiveMigration()` global (BD v13) en DB que contiene colas de subida, no solo cache. | `DatabaseModule.kt` | Room docs (warning de borrado permanente) | Escribir `Migration(13,14)` en adelante + `MigrationTestHelper` en CI. Usar `fallbackToDestructiveMigrationFrom(1..13)` solo para histórico sin schema. |
| 3 | Release firmado con **debug keystore**. | `build.gradle.kts` (`signingConfig = debug`) | MASVS-RESILIENCE/CODE | Keystore de release fuera del repo, firma por variables de entorno/CI. |
| 4 | `allowBackup="true"` sin reglas. Fotos y BD pueden salir por adb/backup. | `AndroidManifest.xml` | MASVS-STORAGE | `allowBackup=false` o `dataExtractionRules` que excluyan BD, prefs y fotos. |
| 5 | Contraseña de terceros (Skyvisor) escrita en `.kiro/agents/user-profile.md`, **trackeado en git**. | `git grep` | MASVS-STORAGE, Supabase checklist | Rotar la contraseña, quitarla del archivo y del historial (`git filter-repo`), añadir `.kiro/agents/user-profile.md` a `.gitignore`. |
| 6 | Permisos excesivos: `ACCESS_BACKGROUND_LOCATION`, `READ/WRITE_EXTERNAL_STORAGE`, `requestLegacyExternalStorage` (targetSdk 34). | Manifest | MASVS-PLATFORM / Google Play policy | Quitar los que no se usan; fotos vía MediaStore/app-specific storage. |

### P1 – robustez y deuda técnica
| # | Hallazgo | Evidencia | Acción |
|---|----------|-----------|--------|
| 7 | 42 `catch (e: Exception)` en código `suspend`: capturan `CancellationException` y rompen la cancelación estructurada. Repositorios devuelven `Result.failure(e)` sin distinguir red vs. HTTP vs. bug. | `CampaignRepositoryImpl`, `*UploadManager`, etc. | Helper `suspendRunCatching` que relance `CancellationException`; jerarquía de errores (`NetworkError`, `Http(code)`, `Unexpected`). |
| 8 | 45 usos de `!!`. | grep | Reemplazar por `?:`/`requireNotNull` con mensaje. |
| 9 | Managers `@Singleton` crean su propio `CoroutineScope(Dispatchers.IO + SupervisorJob())` (4 upload managers) y `Dispatchers.IO` hardcodeado (16 sitios). | `UploadManager.kt`, `SyncPurgeOnUpgrade` | Inyectar `@ApplicationScope` y `DispatcherProvider` (testeable). |
| 10 | 4 flujos casi idénticos (inspección, repair, cleaning, hoist): 4 `UploadManager`, 4 `SyncWorker`, 4 colas. ~1.500 líneas duplicadas. | `sync/` | Extraer `UploadQueueProcessor<T>` genérico; cada flujo aporta solo su operación. |
| 11 | Clases grandes: `RepairRepositoryImpl` 694 l, `RepairDetailViewModel` 619 l, `MissionDashboardViewModel` 522 l, Fragments de 350-450 l. | wc | Partir en casos de uso (domain) y sub-ViewModels; mover reglas de negocio de ViewModel a dominio. |
| 12 | Colección de flows con `collect` en 43 sitios y `repeatOnLifecycle` en solo 26. Riesgo de collectors vivos en background. | grep | Estándar único: `viewLifecycleOwner.repeatOnLifecycle(STARTED)`; helper de extensión. |
| 13 | Repositorios con "cache stale" ante cualquier excepción (ya ocurrió). | Perfil / historial | Fallback offline solo ante `IOException`. Revisar los 8 repositorios con esta regla. |
| 14 | Dependencias desactualizadas y sin catálogo: AGP/Kotlin/Hilt 2.50, Retrofit 2.9, `security-crypto:1.1.0-alpha06` (alpha), Gson (mantenimiento), `compileSdk 34`. | `build.gradle.kts` | Migrar a `libs.versions.toml`, subir a compileSdk/targetSdk 35, Retrofit 2.11 + kotlinx.serialization/Moshi a mediano plazo, Renovate/Dependabot. |
| 15 | `SUPABASE_ANON_KEY` publishable en `build.gradle.kts` (público por diseño, ok), pero URL prod hardcodeada. | build | Mover a `gradle.properties`/CI por flavor (hoy solo `local` lo hace). |
| 16 | Sin certificate pinning ni verificación de integridad. | NetworkModule | Pinning del dominio Supabase (con pin de respaldo) o Play Integrity si se publica. |

### P2 – calidad, escalado, operación
| # | Hallazgo | Acción |
|---|----------|--------|
| 17 | **Tests: 2 archivos** (PasswordHasher, ProgressCalculator) en 21k líneas. Ningún test de ViewModel, repositorio, cola de sync ni migración. | Pirámide: unit (repos, upload managers con `FakeDao`, ViewModels con `kotlinx-coroutines-test`), `MigrationTestHelper`, Room in-memory, 1-2 UI smoke con Espresso. Meta inicial 40% en `domain`+`sync`. |
| 18 | **Sin CI** (no hay `.github/`). | GitHub Actions: `lint`, `detekt`, `ktlint`, `testDebugUnitTest`, `assembleProdRelease`; Firebase upload solo en tag. |
| 19 | Sin análisis estático (detekt/ktlint/Android Lint baseline). | Agregar detekt + ktlint con baseline y subir exigencia gradualmente. |
| 20 | Sin crash reporting ni telemetría de sync (solo 4 `Log.*`). | Firebase Crashlytics + eventos de sync (cola pendiente, fallos por código HTTP). Timber con árbol de release. |
| 21 | Migraciones Supabase aplicadas a mano (Management API/curl), numeración manual, sin entorno staging. | `supabase db push` desde CI, branching/staging; tests de RLS (pgTAP) por rol: técnico, inspector, admin, anon. |
| 22 | `SECURITY DEFINER` en RPC (003, 005, 010): verificar `SET search_path = ''` y que filtren por `auth.uid()`. | Revisión y fix en nueva migración. |
| 23 | Índices: confirmar índices en FK usadas por RLS (`campaign_id`, `inspector_id`, `repair_id`) y envolver `auth.uid()` en `(select auth.uid())`. | Performance Advisor de Supabase + migración de índices. |
| 24 | Un solo módulo Gradle, `dji.*` stubs dentro de `app` (`app/src/main/java/dji/...`). | A mediano plazo: módulos `core`, `data`, `feature-*`, `dji-sdk`; el stub DJI como módulo separado para no mezclar con producción. |
| 25 | UI en XML + ViewBinding, mezclando `adapterPosition`, listas con estado externo. | No migrar a Compose por ahora; fijar regla: estado de ítem en el modelo, `ListAdapter` + `submitList`, sin `notify*` manual. |
| 26 | Carpeta `ios/` con `build/` dentro del repo y documentación suelta (`INSTRUCCIONES-DEV-WEB…md`). | Confirmar si `ios/` sigue vivo; si no, archivar. Mover docs a `docs/`. |

## Plan propuesto
**Sprint 1 (protege datos y seguridad):** #1, #2, #3, #4, #5, #6.
**Sprint 2 (base de calidad):** #17 (migraciones + sync), #18, #19, #7, #8, #13.
**Sprint 3 (escala):** #10, #9, #11, #12, #20, #21–#23.
**Sprint 4 (plataforma):** #14, #15, #16, #24.

## Notas
- Varios cambios requieren decisión tuya (ej. #1: ¿qué hacer con colas viejas incompatibles tras una actualización?; #3: dónde vive el keystore).
- #5 requiere rotar la contraseña; yo no puedo hacerlo.
- Este repo es Android: el `pnpm run build` del checklist no aplica. El build equivalente es `./gradlew :app:assembleLocalDebug testLocalDebugUnitTest`.
