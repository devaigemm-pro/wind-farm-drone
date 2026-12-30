# Releases

## Cómo se publica
1. Merge a `main` con el CI (`ci.yml`) en verde.
2. Crear un tag: `git tag v1.0.0 && git push origin v1.0.0`.
3. `release.yml` corre tests y lint, compila `assembleProdRelease` firmado con el keystore de release,
   verifica la firma y publica a Firebase App Distribution (grupo `testers`).
   El entorno `production` puede exigir aprobación manual (Settings > Environments).

## Secretos requeridos (Settings > Secrets and variables > Actions)
| Secreto | Contenido |
|---|---|
| `KEYSTORE_BASE64` | `base64` del keystore de release (una línea) |
| `KEYSTORE_PASSWORD` | contraseña del keystore |
| `KEY_ALIAS` | alias de la clave (`coreinsight`) |
| `KEY_PASSWORD` | contraseña de la clave |
| `FIREBASE_APP_ID` | App ID de Firebase de la app prod |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | contenido completo del JSON de la cuenta de servicio de Firebase |

## Keystore
- Se genera y se guarda FUERA del repo (`~/.coreinsight-keystore/`). Nunca se commitea (`*.jks` está en `.gitignore`).
- Respaldar `release.jks` y sus contraseñas en un gestor de contraseñas. Si se pierden, no se puede
  actualizar la app en dispositivos que ya la tienen instalada.
- Localmente: definir `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` como variables de
  entorno o en `local.properties`. Sin ellas el build firma con debug (solo para verificación).

## Número de versión
En CI, `versionCode` = `VERSION_BUILD` de `app/version.properties` + `GITHUB_RUN_NUMBER` (siempre creciente).
En local, el upload a Firebase sigue incrementando `version.properties` como antes.

## Migración de firma
La firma de release es distinta de la de debug usada hasta ahora: los testers deben desinstalar la
versión anterior una vez antes de instalar la primera build firmada con el keystore de release.
Subir antes las fotos pendientes de esos equipos.
