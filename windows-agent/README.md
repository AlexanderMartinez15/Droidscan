# DroidScan Agent (Windows 10/11)

`DroidScan.cmd` es el componente Windows: un único archivo autocontenido (cmd + PowerShell 5.1 embebido).
No necesita .NET adicional, instalación ni compilación. La app Android lo copia automáticamente a
`Documents/DroidScan/Agent/` del teléfono; este directorio contiene la misma copia para usarla desde un pendrive.

- Solo lectura. Las pruebas intensivas (estrés CPU, `sfc /verifyonly`) solo se ejecutan si el técnico las autoriza en el teléfono.
- `-ExecutionPolicy Bypass` se aplica únicamente al proceso lanzado; no cambia la política del sistema.
- Temporales: `%TEMP%\DroidScan_*`, eliminados al terminar.
- Opcional: `smartctl.exe` (smartmontools, GPL-2.0) junto al .cmd o instalado; LibreHardwareMonitor (MPL-2.0) en ejecución.
  No se redistribuyen dentro del proyecto para respetar sus licencias.
