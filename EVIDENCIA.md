# Evidencia · Robot Operations Monitor (Valentin Kiper)

Pruebas en un motorola edge 40 con los escenarios de `escenarios/` instalados con `cambiar-mock.ps1`.
El contador «GET · POST» de la parte superior muestra las llamadas reales al mock.

## 1. Arquitectura (MVVM + Repository)
| Carga inicial (GET 1) | Rotación sin nueva consulta (sigue 19:06:57) |
|---|---|
| ![](capturas/01-carga-inicial-normal.png) | ![](capturas/06-filtro-tras-rotacion.png) |

## 2. Persistencia local y fallos
| Error con datos (HTTP 503) | Reapertura del proceso (GET 1), datos desde Room | Flota vacía confirmada (`empty`) | Error sin datos (`pm clear` + `http_error`) |
|---|---|---|---|
| ![](capturas/07-error-con-datos.png) | ![](capturas/08-reapertura-proceso-error-con-datos.png) | ![](capturas/09-flota-vacia-confirmada.png) | ![](capturas/10-error-sin-datos.png) |

## 3. Filtro reactivo
| Críticos: 2 de 3 (R02 batería 15 %, R03 ERROR) | Tras rotar |
|---|---|
| ![](capturas/05-filtro-criticos.png) | ![](capturas/06-filtro-tras-rotacion.png) |

## 4. Validación de solicitudes y feedback
| Bloqueo por telemetría > 30 s | En curso | Aceptada | Rechazada (`operation_rejected`) | Desconocida (`operation_timeout`, POST +1, sin reenvío) |
|---|---|---|---|---|
| ![](capturas/02-bloqueo-telemetria-vieja.png) | ![](capturas/03-solicitud-en-curso.png) | ![](capturas/04-solicitud-aceptada.png) | ![](capturas/11-solicitud-rechazada.png) | ![](capturas/12-resultado-desconocido.png) |
