## Descripción / Description

Describe brevemente qué problema resuelve o qué mejora aporta este Pull Request.
Briefly describe the problem solved or improvement introduced by this Pull Request.

## Tipo de cambio / Type of Change

- [ ] Corrección de error / Bug fix
- [ ] Nueva funcionalidad / New feature
- [ ] Seguridad / Security hardening
- [ ] Documentación / Documentation
- [ ] Mantenimiento / Build, CI, or tests
- [ ] Nombres, formato o documentación sin cambios funcionales / Behavior-preserving naming, formatting, or docs

## Alcance y evidencia / Scope and evidence

- Archivos y áreas afectados / Affected files and areas:
- Contratos o interfaces preservados / Preserved contracts or interfaces:
- Issues separados (si aplica) / Separate issues (if applicable):
- En cambios no funcionales, confirma que no se mezclaron arreglos, eliminación de código ni cambios de dependencias / For non-functional changes, confirm no fixes, code removal, or dependency changes were bundled.

## Verificación / Verification

- [ ] `./gradlew testDebugUnitTest lintDebug assembleDebug` ejecutado y en verde / passes locally
- [ ] Sin dependencias de root ni permisos innecesarios / No root required, minimal permissions preserved
- [ ] Cadena bilingüe coherente (`tr(es, en)`) si aplica a UI / Bilingual UI strings kept in sync if applicable
- [ ] Pruebas unitarias añadidas o actualizadas si aplica / Unit tests added or updated if applicable

## Contexto adicional / Additional Context

Indica dispositivo/versión de Android probada o capturas de pantalla si hay cambios en la interfaz.
Mention tested Android versions/devices or attach screenshots for UI changes.

Registra comandos ejecutados, resultados y limitaciones. Verifica enlaces relativos cuando se cambie documentación y enlaza el CI del commit revisado.
Record commands run, outcomes, limitations, relative-link checks for documentation, and CI for the reviewed commit.
