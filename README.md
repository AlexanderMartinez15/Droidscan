# DroidScan

Herramienta de taller que convierte un teléfono Android en un equipo portátil de diagnóstico para computadoras
Windows 10/11 conectadas por USB. Diagnostica **la computadora**, no el teléfono. 100 % offline, sin root, sin nube,
sin suscripciones y sin instalar nada de forma permanente en la PC.

---

## 1. Arquitectura y por qué es la única viable

Cuando un teléfono se conecta por USB a una PC, **la PC es siempre el host USB** y el teléfono es el periférico.
Un periférico no puede leer el hardware del host: Windows no expone SMART, WMI, eventos ni sensores a dispositivos USB.
Se evaluaron todas las vías:

| Vía | Resultado |
|---|---|
| USB Host / OTG desde Android | No aplica: la PC también es host; dos hosts no se comunican sin un cable puente especial. |
| Android Open Accessory (AOA) | Requiere que la PC envíe comandos AOA con libusb/WinUSB → instalar un driver. Descartado. |
| MTP (Transferencia de archivos) | Windows lo trae integrado. Permite que la PC **vea** archivos del teléfono. AutoRun está bloqueado desde Windows 7: no se puede auto-ejecutar nada. |
| RNDIS / NCM (Anclaje USB) | Windows 10/11 trae el driver. Crea una red **local por el cable** entre PC y teléfono, sin Internet. Ideal para transportar datos en ambos sentidos. |
| ADB | Requiere modo desarrollador en el teléfono y herramientas en la PC. Descartado. |

**Conclusión:** es imprescindible ejecutar código en Windows. DroidScan usa un **agente portátil** de solo lectura que
viaja dentro del propio teléfono y se ejecuta con un doble clic. Es el mínimo técnicamente posible respetando la seguridad de Windows.

```
 Teléfono (DroidScan)                                   PC Windows
 ┌───────────────────────────┐  MTP: el técnico ve   ┌──────────────────────────────┐
 │ Documents/DroidScan/Agent │──── DroidScan.cmd ───▶│ doble clic → UAC (opcional)  │
 │                           │                       │ PowerShell 5.1 + WMI/CIM     │
 │ Servidor HTTP :8765       │◀── JSON diagnóstico ──│ (solo lectura)               │
 │ (solo interfaz rndis/ncm) │──── comandos de ─────▶│ bucle de comandos de pruebas │
 │                           │     prueba            │ navegador → /tests           │
 │ Documents/DroidScan/Inbox │◀── JSON por MTP ──────│ (alternativa sin anclaje)    │
 │ Room · Analyzer · PDF     │                       └──────────────────────────────┘
 └───────────────────────────┘
```

### Flujo real del técnico (lo más cercano posible a los 3 pasos)

1. Abrir DroidScan → **Nuevo diagnóstico** (opcional: cliente, técnico, orden).
2. Conectar el cable USB con «Transferencia de archivos». En la PC: *Este equipo › [teléfono] › Documents › DroidScan › Agent ›*
   doble clic en **DroidScan.cmd** y aceptar UAC (si se rechaza, continúa en modo limitado y marca RESTRICTED).
3. Mientras el agente recopila (~30–60 s), activar **Anclaje USB** en el teléfono (DroidScan abre la pantalla). El resultado llega
   solo, se calcula el Health Score y **se genera el PDF automáticamente** en `Documents/DroidScan/Reportes/`.

Sin anclaje USB, el agente copia el JSON al teléfono por MTP (`Documents/DroidScan/Inbox`) y DroidScan lo importa solo
(requiere autorizar esa carpeta una única vez). En esa modalidad no hay pruebas físicas controladas desde el teléfono.

Interacciones irreducibles en la PC: **un doble clic y un clic en UAC**. Android no permite a apps activar el anclaje USB, por lo que
ese interruptor se toca en el teléfono.

---

## 2. Qué diagnostica (y de dónde sale cada dato)

Todo proviene de APIs nativas de Windows; nada se simula. Si un dato no está disponible, se muestra *No disponible* y
**no penaliza** la puntuación: solo reduce la **cobertura**.

| Área | Fuente |
|---|---|
| Identificación, placa, BIOS, SO, arquitectura | `Win32_ComputerSystem`, `Win32_BIOS`, `Win32_BaseBoard`, `Win32_OperatingSystem`, `%firmware_type%` |
| Activación | `SoftwareLicensingProduct` (LicenseStatus) |
| CPU, carga, estabilidad | `Win32_Processor`, contadores `PerfOS_Processor`/`ProcessorInformation`, eventos WHEA, Kernel-Power 41, Kernel-Processor-Power 37 (estrangulamiento) |
| Temperaturas | `MSAcpi_ThermalZoneTemperature` (admin), LibreHardwareMonitor/OpenHardwareMonitor por WMI si está en ejecución, `nvidia-smi` |
| RAM | `Win32_PhysicalMemory` (tipo DDR por SMBIOS), `Win32_PhysicalMemoryArray` (ranuras), MemoryDiagnostics-Results, WHEA |
| Almacenamiento | `Get-PhysicalDisk`, `Get-StorageReliabilityCounter` (temp., horas, errores, desgaste; admin), `MSStorageDriver_FailurePredictStatus`, `smartctl --json` opcional (reasignados/pendientes/NVMe), eventos disk 7/11/51/153/129, NTFS 55 |
| GPU | `Win32_VideoController`, VRAM real del registro (`qwMemorySize`), contadores GPUEngine, `nvidia-smi` |
| Batería | `Win32_Battery`, `root\wmi` BatteryStaticData/FullChargedCapacity/CycleCount, `powercfg /batteryreport /xml` (archivo temporal borrado) |
| Ventiladores | `Win32_Fan` / LibreHardwareMonitor (muchos equipos no exponen RPM: NOT AVAILABLE) |
| Sistema | PnP con `ConfigManagerErrorCode`, Windows Update **offline** (caché local), `Get-HotFix`, `Repair-WindowsImage -CheckHealth` (solo lectura), eventos críticos, BugCheck 1001, minidumps, Diagnostics-Performance 100 (arranque), registro Uninstall, `Win32_StartupCommand` + firma Authenticode, procesos por CPU/RAM |
| Seguridad | SecurityCenter2, `Get-MpComputerStatus`, `Get-MpThreatDetection`, `Get-NetFirewallProfile`, BitLocker (cmdlet o propiedad Shell sin admin), TPM, Secure Boot, UAC, SMBv1, invitado, RDP, proxy, hosts |
| Heurística | Indicadores (no detecciones): inicio/procesos en Temp/Public, binarios sin firma en inicio, procesos de sistema con CPU alta, proxy, hosts modificado, exclusiones de Defender |
| Red | `Get-NetAdapter`, `Win32_NetworkAdapterConfiguration`, `netsh wlan`, ping solo al **gateway local** |

## 3. Pruebas físicas

Se controlan desde el teléfono (requiere anclaje USB y el agente abierto). El teléfono sirve una página de pruebas
al navegador de la PC (`http://<IP>:8765/tests`) y envía comandos al agente:

| Prueba | Cómo se ejecuta | Sugerencia automática |
|---|---|---|
| Pantalla / píxeles muertos | Colores sólidos a pantalla completa | Técnico |
| Teclado | Diagrama que marca cada tecla pulsada | PASS/WARNING/FAIL según teclas faltantes |
| Mouse / touchpad | Trazo, 3 botones, doble clic, rueda | Sí |
| Pantalla táctil | Rejilla de 48 celdas con eventos touch | Sí / NOT AVAILABLE |
| Altavoces | Voz SAPI + tonos L/R + barrido | Técnico |
| Micrófono | Abre Configuración › Sonido (medidor de entrada) | Técnico |
| Cámara web | Abre la app Cámara de Windows | NOT AVAILABLE si no hay cámara |
| Puertos USB | Referencia + detección de dispositivos nuevos por puerto | PASS al detectar |
| Ethernet / WiFi | Estado de enlace, velocidad, señal, ping al gateway | Sí |
| Bluetooth | Radio PnP + servicio bthserv | Sí |
| Ventiladores | RPM si están expuestas + observación | Sí / técnico |
| Cargador | Detecta conexión/desconexión durante 30 s | Sí |
| Estrés CPU (intensiva) | SHA-256 en todos los hilos 30 s; mide MB/s, % frecuencia, temperatura, WHEA | Sí |
| SFC (intensiva) | `sfc /verifyonly` (no repara) | Sí |

Las pruebas intensivas piden **autorización explícita** en el teléfono. Estados: PASS, FAIL, WARNING, NOT AVAILABLE, SKIPPED, RESTRICTED.
El técnico siempre puede corregir el estado y añadir una nota.

### Novedades 1.2

- **Página extra "Qué reparar"** en el PDF: una quinta página con el PDF separado en dos roles —
  *Recomendaciones* explica causas y evidencia para quien lea el reporte, y la nueva página es un
  **checklist de taller** ordenado por urgencia (Urgente / Importante / Recomendado / Preventivo),
  con casilla de verificación, una sola acción concreta por punto, pieza a reemplazar si aplica y
  un tiempo estimado orientativo. En la app, la pestaña *Hallazgos* ahora tiene casillas para marcar
  cada reparación como resuelta; el progreso se guarda y aparece reflejado en esa página del PDF.
- **Modo automático (teclado Bluetooth, opcional)**: en *Conexión*, con Anclaje USB activo, el
  teléfono puede presentarse ante la PC como un teclado Bluetooth (perfil HID de Android, sin root)
  y escribir por sí mismo el comando que descarga y ejecuta el agente — el técnico no toca el mouse
  ni el teclado de la PC. Requiere emparejar la PC una vez desde Ajustes del teléfono y que la
  sesión de Windows esté abierta y desbloqueada; el aviso de permisos de Windows (UAC) sigue
  apareciendo como siempre. Se puede elegir la distribución de teclado de la PC (US, Latinoamérica,
  España); si algún símbolo no está mapeado para esa distribución, la app lo avisa antes de escribir.

### Novedades 1.1

- **Ficha por equipo.** Cada computadora se identifica por su número de serie (o el UUID de la placa si el fabricante dejó un
  serie genérico). Al conectar un equipo ya atendido, DroidScan avisa: visitas anteriores, fecha, puntuación y cliente.
  En *Historial › Equipos* cada ficha muestra la evolución del Health Score, notas del equipo y todas sus visitas.
  Los reportes se guardan en `Documents/DroidScan/Reportes/<Fabricante_Modelo_Serie>/`.
- **Velocidad de disco** (autorizada, administrador): lee ~1 GB en 12 zonas de cada disco interno sin caché y **sin escribir**,
  y 200 lecturas aleatorias de 4 KB. Referencias mínimas: NVMe 800 MB/s, SSD SATA 250 MB/s, HDD 60 MB/s.
- **Autonomía real de batería**: con el cargador desconectado mide 3 min el consumo (DischargeRate, capacidad restante o porcentaje),
  estima la autonomía con carga completa, detecta caídas bruscas de carga o voltaje y verifica que vuelva a cargar.

## 4. Health Score

Pesos: Almacenamiento 25 · CPU+refrigeración 20 · RAM 15 · SO 15 · Seguridad 10 · Batería 10 · Periféricos 5.
Cada categoría parte de 100 y las reglas restan por evidencia real (ver `analysis/Analyzer.kt`). Las categorías que no aplican
(batería en escritorio) se excluyen y los pesos se **renormalizan**. Una categoría sin datos no puntúa. La **cobertura** es la
proporción ponderada de datos efectivamente obtenidos. Clasificación: 80–100 EXCELENTE, 60–79 REGULAR, 0–59 CRÍTICO; con cobertura < 25 %
se informa *DATOS INSUFICIENTES*. Las fallas críticas (disco con falla predicha, sectores pendientes, desgaste ≥ 100 %, bloques
defectuosos, sin antivirus, firewall apagado, amenazas sin remediar, RAM con errores) se destacan siempre, sea cual sea la puntuación.

## 5. Reporte PDF

`PdfDocument` nativo, A4: **1** Resumen (logo, equipo, serie, fecha, Health Score, cobertura, estado, QR con ID, alertas críticas, orden),
**2** Hardware + pruebas físicas, **3** Sistema y seguridad + red, **4** Recomendaciones (gravedad, causas, acciones, componentes a reemplazar,
observaciones, firmas), **anexos** (datos restringidos y aplicaciones instaladas). Las páginas se extienden automáticamente sin truncar.

## 6. Funciones de taller

Historial (Room), cliente/técnico/orden/observaciones, búsqueda por modelo/serie/cliente/orden, comparación antes/después,
exportación PDF/JSON/CSV a `Documents/DroidScan/Reportes/`, compartir por WhatsApp, Gmail, Bluetooth u otra app,
logo personalizado, español/inglés con cambio inmediato.

## 7. Compilar

Requisitos: Android Studio Koala (2024.1) o superior, JDK 17, Android SDK 34.

```bash
# Android Studio: File › Open › carpeta DroidScan (descarga Gradle 8.7 y dependencias la primera vez)
# Línea de comandos (con Gradle 8.7 instalado):
gradle wrapper --gradle-version 8.7      # genera gradlew y gradle-wrapper.jar
./gradlew testDebugUnitTest              # pruebas unitarias (Analyzer, parser, sugerencias)
./gradlew assembleRelease                # app/build/outputs/apk/release/app-release.apk
```

Sin entorno local: suba el proyecto a GitHub; `.github/workflows/build.yml` compila el APK, ejecuta las pruebas y valida la
sintaxis PowerShell del agente en Windows, dejando el APK y `DroidScan.cmd` como artefactos descargables.

La compilación release usa la firma de depuración para que el APK sea instalable directamente; para distribución configure su propio keystore.

## 8. Instalación y uso

1. Instale el APK (Android 10+). Al abrir, DroidScan copia el agente a `Documents/DroidScan/Agent/`.
2. *Ajustes*: nombre del taller, contacto, técnico, logo, idioma. Opcional: *Autorizar carpeta Inbox* para la vía MTP.
3. Siga el flujo de la sección 1. Para mayor cobertura acepte UAC; para SMART completo lleve `smartctl.exe` junto al agente
   en un pendrive (o use smartmontools instalado en el taller).

## 9. Seguridad y garantías

- Agente de **solo lectura**: no instala, no crea servicios/tareas, no cambia registro ni políticas. Temporales en `%TEMP%\DroidScan_*` eliminados.
- El servidor del teléfono **rechaza** conexiones que no lleguen por la interfaz de anclaje USB (rndis/ncm/usb) — nadie en WiFi puede enviar datos.
- Ni la app ni el agente contactan Internet. La búsqueda de actualizaciones usa `Online=false` (caché local).
- Reparaciones (chkdsk, DISM RestoreHealth, sfc /scannow) **no** se ejecutan: se recomiendan en el reporte.

## 10. Limitaciones conocidas (documentadas, no simuladas)

- No existe ejecución automática legítima al conectar el cable (AutoRun bloqueado por Windows). Mínimo: doble clic + UAC.
- Android no deja que una app active el anclaje USB; en algunos teléfonos MTP y anclaje son excluyentes: el agente sigue
  ejecutándose al cambiar de modo (Explorer lo copia a una carpeta temporal antes de ejecutarlo).
- Temperaturas de CPU/GPU y RPM dependen de que el firmware las exponga; ACPI suele dar la temperatura de una zona térmica, no del núcleo.
- La edad de los HDD y los sectores reasignados requieren administrador; los atributos SMART completos requieren `smartctl`.
- `getUserMedia` no está disponible en páginas HTTP no locales, por eso cámara y micrófono se prueban con las apps nativas de Windows.
- Actualizaciones pendientes: reflejan la última búsqueda que hizo Windows (no se consulta Internet).
- En Android 11+, si se reinstala la app, MediaStore puede crear `DroidScan (1).cmd`; use *Ajustes › Volver a copiar el agente* o borre el antiguo.
- Windows en ARM y Windows 7/8 no se han considerado objetivo.

## 11. Estructura

```
DroidScan/
├── app/src/main/
│   ├── AndroidManifest.xml
│   ├── assets/agent/DroidScan.cmd, LEEME.txt     agente portátil embebido
│   ├── assets/web/tests.html                      página de pruebas servida a la PC
│   └── java/com/droidscan/
│       ├── DroidScanApp.kt, MainActivity.kt
│       ├── transport/  AgentServer, UsbLinkMonitor, AgentInstaller, InboxWatcher
│       ├── data/       Models (parser), Json, Repository, SettingsStore, db/Database (Room)
│       ├── analysis/   Analyzer (Health Score + hallazgos), Format
│       ├── tests/      PhysicalTests (definiciones y sugerencias)
│       ├── report/     PdfReportGenerator, ExportManager
│       ├── i18n/       Lang (ES/EN)
│       └── ui/         AppViewModel, theme, components, screens (Home, Connection, Scan, PhysicalTest, Result, History+Compare, Settings)
├── app/src/test/       AnalyzerTest + fixture de prueba
├── windows-agent/      DroidScan.cmd (misma copia) + README
└── .github/workflows/build.yml
```

## 12. Licencias de terceros

AndroidX/Jetpack Compose/Room (Apache-2.0), ZXing core (Apache-2.0), kotlinx.coroutines (Apache-2.0).
smartmontools (GPL-2.0) y LibreHardwareMonitor (MPL-2.0) son **opcionales y no se redistribuyen**; el agente solo los usa si ya están presentes.
