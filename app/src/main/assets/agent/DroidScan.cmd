@echo off
setlocal
title DroidScan Agent
set "DS_SELF=%~f0"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -Command "$s=[IO.File]::ReadAllText($env:DS_SELF,[Text.Encoding]::UTF8); $i=$s.LastIndexOf('#'+'PS_START'+'#'); Invoke-Expression $s.Substring($i)"
exit /b %errorlevel%
#PS_START#
# =====================================================================================
#  DroidScan Agent 1.1.0  -  Agente portátil de diagnóstico de solo lectura para Windows 10/11
#  - No instala nada, no crea servicios, no modifica el registro ni la configuración.
#  - ExecutionPolicy Bypass se aplica solo a este proceso (no es permanente).
#  - Archivos temporales: %TEMP%\DroidScan_*  (se eliminan al terminar).
#  - Comunicación: HTTP local hacia el teléfono por Anclaje USB (RNDIS/NCM) o archivo por MTP.
#  - Nunca contacta Internet.
# =====================================================================================
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch {}
$AgentVersion = '1.1.0'
$Port = 8765
$Started = Get-Date

function Test-Admin {
    $id = [Security.Principal.WindowsIdentity]::GetCurrent()
    (New-Object Security.Principal.WindowsPrincipal($id)).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

# ---------- Auto-elevación (UAC). Si el técnico la rechaza, se continúa en modo limitado ----------
if (-not (Test-Admin) -and -not $env:DS_NOELEVATE) {
    Write-Host "DroidScan solicita permisos de administrador (lectura de SMART, BitLocker, TPM, eventos)..." -ForegroundColor Cyan
    try {
        Start-Process -FilePath 'cmd.exe' -ArgumentList ('/c ""' + $env:DS_SELF + '""') -Verb RunAs -ErrorAction Stop | Out-Null
        exit 0
    } catch {
        Write-Host "Permisos de administrador rechazados: se ejecutará un diagnóstico limitado (secciones marcadas RESTRICTED)." -ForegroundColor Yellow
    }
}
$IsAdmin = Test-Admin

$script:Notes = New-Object System.Collections.ArrayList
function Note([string]$section, [string]$code, [string]$msg) {
    [void]$script:Notes.Add([ordered]@{ section = $section; code = $code; message = $msg })
}
function Iso($d) { if ($null -eq $d) { return $null }; try { return ([datetime]$d).ToString('s') } catch { return $null } }
function Cim([string]$class, [string]$ns = 'root\cimv2', [string]$filter = $null, [string]$section = '') {
    try {
        if ($filter) { return @(Get-CimInstance -Namespace $ns -ClassName $class -Filter $filter -ErrorAction Stop) }
        return @(Get-CimInstance -Namespace $ns -ClassName $class -ErrorAction Stop)
    } catch {
        $m = $_.Exception.Message
        if ($section) {
            if ($m -match 'denied|denegado|Acceso') { Note $section 'RESTRICTED' "$class requiere administrador" }
            else { Note $section 'NOT_AVAILABLE' "$class no disponible: $m" }
        }
        return @()
    }
}
function Events([hashtable]$filter, [int]$max = 2000) {
    try { return @(Get-WinEvent -FilterHashtable $filter -MaxEvents $max -ErrorAction Stop) } catch { return @() }
}
function Step([string]$t) { Write-Host ("  > " + $t) -ForegroundColor Gray }
function Num($v) { if ($null -eq $v) { return $null }; try { return [double]$v } catch { return $null } }

$Since30 = (Get-Date).AddDays(-30)
$Since90 = (Get-Date).AddDays(-90)

# ================================== RECOLECCIÓN ==================================
function Get-Identity {
    Step 'Identificación del equipo'
    $cs = Cim Win32_ComputerSystem -section identity | Select-Object -First 1
    $bios = Cim Win32_BIOS -section identity | Select-Object -First 1
    $bb = Cim Win32_BaseBoard -section identity | Select-Object -First 1
    $os = Cim Win32_OperatingSystem -section identity | Select-Object -First 1
    $enc = Cim Win32_SystemEnclosure | Select-Object -First 1
    $csp = Cim Win32_ComputerSystemProduct | Select-Object -First 1
    $chassisTypes = @(); if ($enc) { $chassisTypes = @($enc.ChassisTypes) }
    $laptopTypes = 8, 9, 10, 11, 12, 14, 18, 21, 30, 31, 32
    $isLaptop = $false; foreach ($t in $chassisTypes) { if ($laptopTypes -contains [int]$t) { $isLaptop = $true } }
    if ($cs -and $cs.PCSystemType -eq 2) { $isLaptop = $true }
    $chassis = 'Desktop'; if ($isLaptop) { $chassis = 'Laptop' }
    if ($chassisTypes -contains 13) { $chassis = 'AllInOne' }

    $displayVersion = $null
    try { $cv = Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion' -ErrorAction Stop; $displayVersion = $cv.DisplayVersion; if (-not $displayVersion) { $displayVersion = $cv.ReleaseId } } catch {}

    Step 'Estado de activación de Windows'
    $act = $null
    try {
        $lic = @(Get-CimInstance SoftwareLicensingProduct -Filter "ApplicationID='55c92734-d682-4d71-983e-d6ec3f16059f' AND PartialProductKey IS NOT NULL" -ErrorAction Stop) | Select-Object -First 1
        if ($lic) {
            $names = @{ 0 = 'Unlicensed'; 1 = 'Licensed'; 2 = 'OOBGrace'; 3 = 'OOTGrace'; 4 = 'NonGenuineGrace'; 5 = 'Notification'; 6 = 'ExtendedGrace' }
            $act = [ordered]@{ status = $names[[int]$lic.LicenseStatus]; code = [int]$lic.LicenseStatus; product = $lic.Name; channel = $lic.ProductKeyChannel }
        } else { $act = [ordered]@{ status = 'NoKey'; code = -1; product = $null; channel = $null } }
    } catch { Note 'identity' 'NOT_AVAILABLE' 'No se pudo consultar la activación' }

    $serial = $null; if ($bios) { $serial = $bios.SerialNumber }
    if ((-not $serial -or $serial -match 'O\.?E\.?M|Default|To be filled|^0+$') -and $csp) { $serial = $csp.IdentifyingNumber }
    $uptime = $null; if ($os) { $uptime = [math]::Round(((Get-Date) - $os.LastBootUpTime).TotalHours, 1) }
    [ordered]@{
        manufacturer = $(if ($cs) { $cs.Manufacturer }); model = $(if ($cs) { $cs.Model }); serial = $serial
        computerName = $env:COMPUTERNAME; domain = $(if ($cs) { $cs.Domain }); uuid = $(if ($csp) { $csp.UUID })
        chassis = $chassis; isLaptop = $isLaptop
        motherboard = [ordered]@{ manufacturer = $(if ($bb) { $bb.Manufacturer }); product = $(if ($bb) { $bb.Product }); serial = $(if ($bb) { $bb.SerialNumber }); version = $(if ($bb) { $bb.Version }) }
        bios = [ordered]@{ vendor = $(if ($bios) { $bios.Manufacturer }); version = $(if ($bios) { $bios.SMBIOSBIOSVersion }); releaseDate = $(if ($bios) { Iso $bios.ReleaseDate }); mode = $env:firmware_type }
        os = [ordered]@{ caption = $(if ($os) { $os.Caption }); version = $(if ($os) { $os.Version }); build = $(if ($os) { $os.BuildNumber }); displayVersion = $displayVersion
            architecture = $(if ($os) { $os.OSArchitecture }); installDate = $(if ($os) { Iso $os.InstallDate }); lastBoot = $(if ($os) { Iso $os.LastBootUpTime }); uptimeHours = $uptime }
        activation = $act
    }
}

function Get-ThermalZones {
    $zones = @()
    foreach ($z in (Cim MSAcpi_ThermalZoneTemperature 'root\wmi' -section 'cooling')) {
        $c = [math]::Round(($z.CurrentTemperature / 10.0) - 273.15, 1)
        if ($c -gt 0 -and $c -lt 130) { $zones += [ordered]@{ name = $z.InstanceName; tempC = $c } }
    }
    return , $zones
}
function Get-LhmSensors {
    foreach ($ns in 'root\LibreHardwareMonitor', 'root\OpenHardwareMonitor') {
        try {
            $s = @(Get-CimInstance -Namespace $ns -ClassName Sensor -ErrorAction Stop)
            if ($s.Count -gt 0) { return @{ source = $ns; sensors = $s } }
        } catch {}
    }
    return $null
}
$script:Lhm = $null

function Get-Cpu {
    Step 'Procesador (5 muestras de carga)'
    $p = Cim Win32_Processor -section cpu
    $first = $p | Select-Object -First 1
    $samples = @()
    for ($i = 0; $i -lt 5; $i++) {
        $t = Cim Win32_PerfFormattedData_PerfOS_Processor -filter "Name='_Total'" | Select-Object -First 1
        if ($t) { $samples += [int]$t.PercentProcessorTime }
        Start-Sleep -Milliseconds 700
    }
    $perf = Cim Win32_PerfFormattedData_Counters_ProcessorInformation -filter "Name='_Total'" | Select-Object -First 1
    $temp = $null; $src = $null
    if ($script:Lhm) {
        $cpuT = @($script:Lhm.sensors | Where-Object { $_.SensorType -eq 'Temperature' -and $_.Parent -match 'cpu' -and $_.Name -match 'Package|Tctl|Core \(Tctl|Average' })
        if ($cpuT.Count -gt 0) { $temp = [math]::Round(($cpuT | Measure-Object -Property Value -Maximum).Maximum, 1); $src = $script:Lhm.source }
    }
    if ($null -eq $temp) {
        $z = Get-ThermalZones
        if ($z.Count -gt 0) { $temp = ($z | ForEach-Object { $_.tempC } | Measure-Object -Maximum).Maximum; $src = 'ACPI ThermalZone' }
    }
    $whea = (Events @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-WHEA-Logger'; StartTime = $Since30 }).Count
    $kp41 = (Events @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-Kernel-Power'; Id = 41; StartTime = $Since30 }).Count
    $thr = (Events @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-Kernel-Processor-Power'; Id = 37; StartTime = $Since30 }).Count
    $avg = $null; if ($samples.Count) { $avg = [math]::Round(($samples | Measure-Object -Average).Average, 1) }
    [ordered]@{
        name = $(if ($first) { $first.Name.Trim() }); manufacturer = $(if ($first) { $first.Manufacturer }); sockets = @($p).Count
        cores = ($p | Measure-Object -Property NumberOfCores -Sum).Sum; threads = ($p | Measure-Object -Property NumberOfLogicalProcessors -Sum).Sum
        maxClockMHz = $(if ($first) { $first.MaxClockSpeed }); currentClockMHz = $(if ($first) { $first.CurrentClockSpeed })
        loadAvg = $avg; loadSamples = $samples
        perfPercentOfMax = $(if ($perf) { $perf.PercentofMaximumFrequency }); performancePercent = $(if ($perf) { $perf.PercentProcessorPerformance })
        temperatureC = $temp; tempSource = $src
        wheaErrors30d = $whea; kernelPower41_30d = $kp41; thermalThrottleEvents30d = $thr
        virtualization = $(if ($first) { $first.VirtualizationFirmwareEnabled })
    }
}

function Get-Memory {
    Step 'Memoria RAM'
    $os = Cim Win32_OperatingSystem | Select-Object -First 1
    $mods = Cim Win32_PhysicalMemory -section memory
    $arr = Cim Win32_PhysicalMemoryArray | Where-Object { $_.Use -eq 3 -or $_.Use -eq $null }
    $typeMap = @{ 20 = 'DDR'; 21 = 'DDR2'; 22 = 'DDR2 FB-DIMM'; 24 = 'DDR3'; 26 = 'DDR4'; 27 = 'LPDDR'; 28 = 'LPDDR2'; 29 = 'LPDDR3'; 30 = 'LPDDR4'; 34 = 'DDR5'; 35 = 'LPDDR5' }
    $ff = @{ 8 = 'DIMM'; 12 = 'SODIMM'; 0 = 'Unknown' }
    $list = @()
    foreach ($m in $mods) {
        $t = $typeMap[[int]$m.SMBIOSMemoryType]; if (-not $t) { $t = "SMBIOS $($m.SMBIOSMemoryType)" }
        $list += [ordered]@{ slot = $m.DeviceLocator; bank = $m.BankLabel; capacityBytes = [int64]$m.Capacity; type = $t
            speedMHz = $m.Speed; configuredMHz = $m.ConfiguredClockSpeed; manufacturer = $(if ($m.Manufacturer) { $m.Manufacturer.Trim() })
            partNumber = $(if ($m.PartNumber) { $m.PartNumber.Trim() }); formFactor = $ff[[int]$m.FormFactor] }
    }
    $slots = ($arr | Measure-Object -Property MemoryDevices -Sum).Sum
    $maxCap = ($arr | Measure-Object -Property MaxCapacityEx -Sum).Sum
    $diag = @()
    foreach ($e in (Events @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-MemoryDiagnostics-Results'; StartTime = (Get-Date).AddDays(-365) } 10)) {
        $diag += [ordered]@{ date = Iso $e.TimeCreated; passed = ($e.Id -eq 1101); id = $e.Id }
    }
    $wheaMem = @(Events @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-WHEA-Logger'; StartTime = $Since30 } | Where-Object { $_.Message -match 'memor' }).Count
    $total = $null; $avail = $null; $used = $null
    if ($os) { $total = [int64]$os.TotalVisibleMemorySize * 1024; $avail = [int64]$os.FreePhysicalMemory * 1024; $used = [math]::Round(100 * (1 - $avail / $total), 1) }
    [ordered]@{ totalBytes = $total; installedBytes = ($mods | Measure-Object -Property Capacity -Sum).Sum; availableBytes = $avail; usedPercent = $used
        slotsTotal = $slots; slotsUsed = @($mods).Count; maxCapacityBytes = $(if ($maxCap) { [int64]$maxCap * 1024 })
        modules = $list; memDiagResults = $diag; wheaMemoryEvents30d = $wheaMem }
}

function Find-Smartctl {
    $c = @("$env:ProgramFiles\smartmontools\bin\smartctl.exe", "${env:ProgramFiles(x86)}\smartmontools\bin\smartctl.exe")
    $here = Split-Path -Parent $env:DS_SELF
    if ($here) { $c = @((Join-Path $here 'smartctl.exe')) + $c }
    foreach ($p in $c) { if ($p -and (Test-Path $p)) { return $p } }
    $g = Get-Command smartctl.exe -ErrorAction SilentlyContinue
    if ($g) { return $g.Source }
    return $null
}

function Get-Storage {
    Step 'Almacenamiento (SMART / fiabilidad)'
    $disks = @()
    $pd = @(); try { $pd = @(Get-PhysicalDisk -ErrorAction Stop) } catch { Note 'storage' 'NOT_AVAILABLE' 'Get-PhysicalDisk no disponible' }
    $fp = Cim MSStorageDriver_FailurePredictStatus 'root\wmi' -section 'storage'
    $smartctl = Find-Smartctl
    $scanned = @{}
    if ($smartctl -and $IsAdmin) {
        try {
            $scan = (& $smartctl --scan-open --json 2>$null | Out-String | ConvertFrom-Json)
            foreach ($d in $scan.devices) { $scanned[$d.name] = $d }
        } catch {}
    } elseif (-not $smartctl) { Note 'storage' 'INFO' 'smartctl.exe no encontrado: se usan contadores de fiabilidad de Windows' }
    $wd = Cim Win32_DiskDrive
    foreach ($d in $pd) {
        $rel = $null
        try {
            $r = $d | Get-StorageReliabilityCounter -ErrorAction Stop
            $rel = [ordered]@{ temperatureC = $r.Temperature; temperatureMaxC = $r.TemperatureMax; powerOnHours = $r.PowerOnHours
                readErrorsTotal = $r.ReadErrorsTotal; writeErrorsTotal = $r.WriteErrorsTotal; readErrorsUncorrected = $r.ReadErrorsUncorrected
                writeErrorsUncorrected = $r.WriteErrorsUncorrected; wearPercent = $r.Wear; startStopCycles = $r.StartStopCycleCount; loadUnloadCycles = $r.LoadUnloadCycleCount }
        } catch { if (-not $IsAdmin) { Note 'storage' 'RESTRICTED' "Contadores SMART del disco $($d.DeviceId) requieren administrador" } }
        $predict = $null
        $win = $wd | Where-Object { $_.Index -eq [int]$d.DeviceId } | Select-Object -First 1
        if ($win) { $f = $fp | Where-Object { "$($_.InstanceName)".StartsWith("$($win.PNPDeviceID)", [StringComparison]::OrdinalIgnoreCase) } | Select-Object -First 1; if ($f) { $predict = [bool]$f.PredictFailure } }
        $sm = $null
        if ($smartctl -and $IsAdmin) {
            try {
                $j = (& $smartctl -a -j "/dev/pd$($d.DeviceId)" 2>$null | Out-String | ConvertFrom-Json)
                $attr = @{}; foreach ($a in $j.ata_smart_attributes.table) { $attr[[int]$a.id] = $a.raw.value }
                $nv = $j.nvme_smart_health_information_log
                $sm = [ordered]@{ available = $true; passed = $j.smart_status.passed
                    reallocated = $attr[5]; pending = $attr[197]; uncorrectable = $attr[198]; reportedUncorrect = $attr[187]
                    percentUsed = $(if ($nv) { $nv.percentage_used }); mediaErrors = $(if ($nv) { $nv.media_errors }); availableSpare = $(if ($nv) { $nv.available_spare })
                    powerOnHours = $j.power_on_time.hours; temperatureC = $j.temperature.current }
            } catch {}
        }
        $vols = @()
        try {
            foreach ($part in @(Get-Partition -DiskNumber $d.DeviceId -ErrorAction Stop | Where-Object { $_.DriveLetter })) {
                $ld = Cim Win32_LogicalDisk -filter "DeviceID='$($part.DriveLetter):'" | Select-Object -First 1
                if ($ld) { $vols += [ordered]@{ letter = "$($part.DriveLetter):"; label = $ld.VolumeName; fs = $ld.FileSystem; sizeBytes = [int64]$ld.Size; freeBytes = [int64]$ld.FreeSpace } }
            }
        } catch {}
        $media = "$($d.MediaType)"; if ($d.BusType -eq 'NVMe') { $media = 'NVMe' }
        $disks += [ordered]@{ number = [int]$d.DeviceId; model = $d.FriendlyName; serial = $(if ($d.SerialNumber) { $d.SerialNumber.Trim() }); mediaType = $media
            busType = "$($d.BusType)"; sizeBytes = [int64]$d.Size; health = "$($d.HealthStatus)"; operationalStatus = (@($d.OperationalStatus) -join ',')
            predictFailure = $predict; firmware = $d.FirmwareVersion; reliability = $rel; smartctl = $sm; volumes = $vols }
    }
    $ev = [ordered]@{
        badBlock7 = (Events @{ LogName = 'System'; ProviderName = 'disk'; Id = 7; StartTime = $Since30 }).Count
        controllerError11 = (Events @{ LogName = 'System'; ProviderName = 'disk'; Id = 11; StartTime = $Since30 }).Count
        pagingError51 = (Events @{ LogName = 'System'; ProviderName = 'disk'; Id = 51; StartTime = $Since30 }).Count
        retried153 = (Events @{ LogName = 'System'; ProviderName = 'disk'; Id = 153; StartTime = $Since30 }).Count
        resetStorahci129 = (Events @{ LogName = 'System'; Id = 129; StartTime = $Since30 }).Count
        ntfsCorruption55 = (Events @{ LogName = 'System'; ProviderName = 'Ntfs', 'Microsoft-Windows-Ntfs'; Id = 55; StartTime = $Since30 }).Count
    }
    [ordered]@{ disks = $disks; diskEvents30d = $ev; smartctlPath = $smartctl }
}

function Get-Gpu {
    Step 'Tarjeta gráfica'
    $list = @()
    $regMem = @{}
    try {
        Get-ChildItem 'HKLM:\SYSTEM\CurrentControlSet\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}' -ErrorAction Stop | ForEach-Object {
            $p = Get-ItemProperty $_.PSPath -ErrorAction SilentlyContinue
            if ($p -and $p.DriverDesc -and $p.'HardwareInformation.qwMemorySize') { $regMem[$p.DriverDesc] = [int64]$p.'HardwareInformation.qwMemorySize' }
        }
    } catch {}
    $util = $null
    $eng = Cim Win32_PerfFormattedData_GPUPerformanceCounters_GPUEngine
    if (@($eng).Count -gt 0) {
        $u3d = @($eng | Where-Object { $_.Name -match 'engtype_3D' } | Measure-Object -Property UtilizationPercentage -Sum).Sum
        if ($null -ne $u3d) { $util = [math]::Min(100, [int]$u3d) }
    }
    $nvTemp = $null
    $nvsmi = "$env:ProgramFiles\NVIDIA Corporation\NVSMI\nvidia-smi.exe"; if (-not (Test-Path $nvsmi)) { $nvsmi = "$env:windir\System32\nvidia-smi.exe" }
    if (Test-Path $nvsmi) { try { $nvTemp = [int]((& $nvsmi --query-gpu=temperature.gpu --format=csv,noheader 2>$null | Select-Object -First 1).Trim()) } catch {} }
    foreach ($v in (Cim Win32_VideoController -section gpu)) {
        $vram = $regMem[$v.Name]; if (-not $vram -and $v.AdapterRAM) { $vram = [int64][uint32]$v.AdapterRAM }
        $temp = $null; if ($v.Name -match 'NVIDIA') { $temp = $nvTemp }
        if (-not $temp -and $script:Lhm) {
            $gt = @($script:Lhm.sensors | Where-Object { $_.SensorType -eq 'Temperature' -and $_.Parent -match 'gpu' -and $_.Name -match 'Core|GPU' })
            if ($gt.Count) { $temp = [math]::Round(($gt | Measure-Object -Property Value -Maximum).Maximum, 1) }
        }
        $res = $null; if ($v.CurrentHorizontalResolution) { $res = "$($v.CurrentHorizontalResolution)x$($v.CurrentVerticalResolution)" }
        $list += [ordered]@{ name = $v.Name; vramBytes = $vram; driverVersion = $v.DriverVersion; driverDate = Iso $v.DriverDate
            status = $v.Status; errorCode = $v.ConfigManagerErrorCode; resolution = $res; refreshHz = $v.CurrentRefreshRate
            utilizationPercent = $util; temperatureC = $temp }
    }
    return , $list
}

function Get-Battery {
    Step 'Batería'
    $b = Cim Win32_Battery | Select-Object -First 1
    if (-not $b) { return [ordered]@{ present = $false } }
    $design = $null; $full = $null; $cycles = $null; $chem = $null; $src = 'WMI'
    $st = Cim BatteryStaticData 'root\wmi' | Select-Object -First 1; if ($st) { $design = $st.DesignedCapacity }
    $fc = Cim BatteryFullChargedCapacity 'root\wmi' | Select-Object -First 1; if ($fc) { $full = $fc.FullChargedCapacity }
    $cc = Cim BatteryCycleCount 'root\wmi' | Select-Object -First 1; if ($cc) { $cycles = $cc.CycleCount }
    $bs = Cim BatteryStatus 'root\wmi' | Select-Object -First 1
    if (-not $design -or -not $full -or -not $cycles) {
        $tmp = Join-Path $env:TEMP ("DroidScan_battery_{0}.xml" -f [guid]::NewGuid().ToString('N'))
        try {
            & powercfg.exe /batteryreport /xml /output $tmp 2>&1 | Out-Null
            if (Test-Path $tmp) {
                [xml]$x = Get-Content $tmp -Raw
                $bat = $x.SelectNodes("//*[local-name()='Battery']") | Select-Object -First 1
                if ($bat) {
                    if (-not $design) { $design = [int64]$bat.SelectSingleNode("*[local-name()='DesignCapacity']").InnerText }
                    if (-not $full) { $full = [int64]$bat.SelectSingleNode("*[local-name()='FullChargeCapacity']").InnerText }
                    $cn = $bat.SelectSingleNode("*[local-name()='CycleCount']"); if ($cn -and -not $cycles) { $cycles = [int]$cn.InnerText }
                    $ch = $bat.SelectSingleNode("*[local-name()='Chemistry']"); if ($ch) { $chem = $ch.InnerText }
                    $src = 'powercfg'
                }
            }
        } catch {} finally { if (Test-Path $tmp) { Remove-Item $tmp -Force -ErrorAction SilentlyContinue } }
    }
    $deg = $null; if ($design -and $full -and $design -gt 0) { $deg = [math]::Round(100 * (1 - $full / $design), 1) }
    $onAc = $null; $charging = $null
    if ($bs) { $onAc = [bool]$bs.PowerOnline; $charging = [bool]$bs.Charging } else { $onAc = @(2, 6, 7, 8, 9) -contains [int]$b.BatteryStatus }
    if ($cycles -eq 0) { $cycles = $null; Note 'battery' 'INFO' 'El firmware no reporta ciclos de carga' }
    [ordered]@{ present = $true; name = $b.Name; chargePercent = $b.EstimatedChargeRemaining; statusCode = $b.BatteryStatus; onAc = $onAc; charging = $charging
        designCapacityMWh = $design; fullChargeCapacityMWh = $full; cycleCount = $cycles; degradationPercent = $deg; chemistry = $chem; source = $src
        estimatedRuntimeMin = $(if ($b.EstimatedRunTime -and $b.EstimatedRunTime -lt 71582788) { $b.EstimatedRunTime }) }
}

function Get-Cooling {
    Step 'Refrigeración'
    $fans = @()
    foreach ($f in (Cim Win32_Fan)) { $fans += [ordered]@{ name = $f.Name; status = $f.Status; rpm = $f.DesiredSpeed; source = 'Win32_Fan' } }
    $sensors = @()
    if ($script:Lhm) {
        foreach ($s in $script:Lhm.sensors | Where-Object { $_.SensorType -in 'Temperature', 'Fan' }) {
            $sensors += [ordered]@{ type = $s.SensorType; name = "$($s.Parent) $($s.Name)"; value = [math]::Round($s.Value, 1) }
            if ($s.SensorType -eq 'Fan') { $fans += [ordered]@{ name = $s.Name; status = 'OK'; rpm = [int]$s.Value; source = $script:Lhm.source } }
        }
    } else { Note 'cooling' 'INFO' 'LibreHardwareMonitor no está en ejecución: temperaturas/RPM limitadas a ACPI' }
    [ordered]@{ thermalZones = (Get-ThermalZones); fans = $fans; sensors = $sensors; lhmSource = $(if ($script:Lhm) { $script:Lhm.source }) }
}

$CmErr = @{ 1 = 'Mal configurado'; 3 = 'Controlador dañado o sin recursos'; 10 = 'No puede iniciar'; 12 = 'Conflicto de recursos'; 14 = 'Requiere reinicio'
    18 = 'Reinstalar controlador'; 19 = 'Registro dañado'; 21 = 'Se está eliminando'; 22 = 'Deshabilitado'; 24 = 'No presente / sin controlador'
    28 = 'Controlador no instalado'; 31 = 'No funciona correctamente'; 39 = 'Controlador dañado'; 43 = 'Detenido por fallo reportado'; 48 = 'Controlador bloqueado' }

function Get-OsHealth {
    Step 'Sistema operativo: dispositivos y controladores'
    $pnp = Cim Win32_PnPEntity -section os
    $script:Pnp = $pnp
    $prob = @()
    foreach ($d in $pnp | Where-Object { $_.ConfigManagerErrorCode -and $_.ConfigManagerErrorCode -ne 0 -and $_.ConfigManagerErrorCode -ne 45 -and $_.Present -ne $false }) {
        $prob += [ordered]@{ name = $(if ($d.Name) { $d.Name } else { $d.DeviceID }); class = $d.PNPClass; errorCode = [int]$d.ConfigManagerErrorCode; errorText = $CmErr[[int]$d.ConfigManagerErrorCode] }
    }

    Step 'Actualizaciones pendientes (caché local, sin Internet)'
    $upd = [ordered]@{ count = $null; source = 'WindowsUpdate-offline-cache'; items = @(); error = $null }
    $job = Start-Job -ScriptBlock {
        $s = New-Object -ComObject Microsoft.Update.Session; $q = $s.CreateUpdateSearcher(); $q.Online = $false
        $r = $q.Search("IsInstalled=0 and IsHidden=0"); $o = @(); foreach ($u in $r.Updates) { $o += $u.Title }; $o
    }
    if (Wait-Job $job -Timeout 60) { try { $items = @(Receive-Job $job -ErrorAction Stop); $upd.count = $items.Count; $upd.items = @($items | Select-Object -First 25) } catch { $upd.error = $_.Exception.Message } }
    else { $upd.error = 'timeout' }
    Remove-Job $job -Force -ErrorAction SilentlyContinue
    $hf = @(); try { $hf = @(Get-HotFix -ErrorAction Stop | Where-Object { $_.InstalledOn } | Sort-Object InstalledOn -Descending) } catch {}
    $wuLast = $null
    try { $wuLast = (New-Object -ComObject Microsoft.Update.AutoUpdate).Results.LastInstallationSuccessDate } catch {}

    Step 'Integridad de la imagen de Windows (DISM CheckHealth, solo lectura)'
    $cs = [ordered]@{ state = $null }
    if ($IsAdmin) { try { $r = Repair-WindowsImage -Online -CheckHealth -ErrorAction Stop; $cs.state = "$($r.ImageHealthState)" } catch { $cs.state = 'Error'; Note 'os' 'NOT_AVAILABLE' 'DISM CheckHealth falló' } }
    else { Note 'os' 'RESTRICTED' 'DISM CheckHealth requiere administrador' }

    Step 'Eventos críticos y pantallazos azules'
    $crit = Events @{ LogName = 'System'; Level = 1; StartTime = $Since30 }
    $err = Events @{ LogName = 'System'; Level = 2; StartTime = $Since30 } 3000
    $top = @($err + $crit | Group-Object ProviderName | Sort-Object Count -Descending | Select-Object -First 8 | ForEach-Object { [ordered]@{ source = $_.Name; count = $_.Count } })
    $bug = Events @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-WER-SystemErrorReporting'; Id = 1001; StartTime = $Since90 } 50
    $bsodList = @(); foreach ($e in $bug | Select-Object -First 5) { $code = $null; if ($e.Message -match '0x[0-9a-fA-F]{8}') { $code = $Matches[0] }; $bsodList += [ordered]@{ date = Iso $e.TimeCreated; code = $code } }
    $dumps = 0; try { $dumps = @(Get-ChildItem "$env:windir\Minidump" -Filter *.dmp -ErrorAction Stop).Count } catch {}
    $unexp = (Events @{ LogName = 'System'; ProviderName = 'EventLog'; Id = 6008; StartTime = $Since30 }).Count
    $boot = [ordered]@{ lastMs = $null; avgMs = $null; samples = 0 }
    $bt = Events @{ LogName = 'Microsoft-Windows-Diagnostics-Performance/Operational'; Id = 100 } 10
    if ($bt.Count) {
        $vals = @(); foreach ($e in $bt) { try { $x = [xml]$e.ToXml(); $v = ($x.Event.EventData.Data | Where-Object { $_.Name -eq 'BootTime' }).'#text'; if ($v) { $vals += [int]$v } } catch {} }
        if ($vals.Count) { $boot.lastMs = $vals[0]; $boot.avgMs = [int]($vals | Measure-Object -Average).Average; $boot.samples = $vals.Count }
    } elseif (-not $IsAdmin) { Note 'os' 'RESTRICTED' 'Tiempo de arranque requiere administrador' }

    Step 'Aplicaciones instaladas y programas de inicio'
    $apps = @{}
    foreach ($k in 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*', 'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*', 'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*') {
        try { foreach ($a in Get-ItemProperty $k -ErrorAction Stop) { if ($a.DisplayName -and -not $a.SystemComponent -and -not $a.ParentKeyName) { $apps[$a.DisplayName] = [ordered]@{ name = $a.DisplayName; version = $a.DisplayVersion; publisher = $a.Publisher } } } } catch {}
    }
    $appList = @($apps.Values | Sort-Object { $_.name })
    $startup = @()
    foreach ($s in (Cim Win32_StartupCommand)) {
        $path = $null; if ($s.Command -match '^"([^"]+)"') { $path = $Matches[1] } elseif ($s.Command -match '^(\S+\.exe)') { $path = $Matches[1] }
        $sig = $null; if ($path) { $path = [Environment]::ExpandEnvironmentVariables($path); if (Test-Path $path) { try { $sig = "$((Get-AuthenticodeSignature $path).Status)" } catch {} } }
        $startup += [ordered]@{ name = $s.Name; command = $s.Command; location = $s.Location; user = $s.User; signature = $sig; path = $path }
    }

    Step 'Procesos con mayor consumo'
    [void](Cim Win32_PerfFormattedData_PerfProc_Process); Start-Sleep -Milliseconds 1200
    $threads = [Environment]::ProcessorCount
    $pp = Cim Win32_PerfFormattedData_PerfProc_Process | Where-Object { $_.Name -notin '_Total', 'Idle' }
    $byCpu = @($pp | Sort-Object PercentProcessorTime -Descending | Select-Object -First 8)
    $byMem = @($pp | Sort-Object WorkingSetPrivate -Descending | Select-Object -First 8)
    $tp = @{}
    foreach ($p in $byCpu + $byMem) {
        $path = $null; try { $path = (Get-Process -Id $p.IDProcess -ErrorAction Stop).Path } catch {}
        $tp[[int]$p.IDProcess] = [ordered]@{ name = $p.Name; pid = [int]$p.IDProcess; cpuPercent = [math]::Round($p.PercentProcessorTime / $threads, 1); memoryMB = [math]::Round($p.WorkingSetPrivate / 1MB, 0); path = $path }
    }

    [ordered]@{ problemDevices = $prob; missingDrivers = @($prob | Where-Object { $_.errorCode -eq 28 }).Count
        pendingUpdates = $upd; lastHotfix = $(if ($hf.Count) { [ordered]@{ id = $hf[0].HotFixID; date = Iso $hf[0].InstalledOn } }); hotfixCount = $hf.Count; wuLastInstall = Iso $wuLast
        componentStore = $cs; criticalEvents30d = $crit.Count; errorEvents30d = $err.Count; topErrorSources = $top
        bsod = [ordered]@{ count90d = $bug.Count; count30d = @($bug | Where-Object { $_.TimeCreated -gt $Since30 }).Count; last = $bsodList; minidumps = $dumps }
        unexpectedShutdowns30d = $unexp; bootTime = $boot
        installedApps = [ordered]@{ count = $appList.Count; items = @($appList | Select-Object -First 400) }
        startup = $startup; topProcesses = @($tp.Values | Sort-Object { $_.cpuPercent } -Descending) }
}

function Get-Security {
    Step 'Seguridad'
    $h = New-Object System.Collections.ArrayList
    $av = @()
    foreach ($a in (Cim AntiVirusProduct 'root\SecurityCenter2' -section security)) {
        $hex = '{0:X6}' -f [int]$a.productState
        $av += [ordered]@{ name = $a.displayName; enabled = ($hex.Substring(2, 2) -in '10', '11'); upToDate = ($hex.Substring(4, 2) -eq '00'); state = $hex; exe = $a.pathToSignedProductExe }
    }
    $def = [ordered]@{ available = $false }
    try {
        $m = Get-MpComputerStatus -ErrorAction Stop
        $def = [ordered]@{ available = $true; serviceEnabled = $m.AMServiceEnabled; antivirusEnabled = $m.AntivirusEnabled; realTime = $m.RealTimeProtectionEnabled
            signatureLastUpdated = Iso $m.AntivirusSignatureLastUpdated; signatureAgeDays = $m.AntivirusSignatureAge; tamperProtected = $m.IsTamperProtected
            lastQuickScan = Iso $m.QuickScanEndTime; threatsRecent = @(); exclusionsCount = $null; runningMode = "$($m.AMRunningMode)" }
        try {
            foreach ($t in @(Get-MpThreatDetection -ErrorAction Stop | Where-Object { $_.InitialDetectionTime -gt $Since90 } | Select-Object -First 10)) {
                $name = $null; try { $name = (Get-MpThreat -ThreatID $t.ThreatID -ErrorAction Stop).ThreatName } catch {}
                $def.threatsRecent += [ordered]@{ name = $name; date = Iso $t.InitialDetectionTime; actionSuccess = $t.ActionSuccess; resources = (@($t.Resources) | Select-Object -First 2) -join '; ' }
            }
        } catch {}
        try { $p = Get-MpPreference -ErrorAction Stop; $ex = @($p.ExclusionPath) + @($p.ExclusionProcess) | Where-Object { $_ -and $_ -notmatch 'N/A' }; if ($IsAdmin) { $def.exclusionsCount = @($ex).Count } } catch {}
    } catch { Note 'security' 'NOT_AVAILABLE' 'Windows Defender no disponible o deshabilitado por otro antivirus' }
    $fw = @(); try { foreach ($p in Get-NetFirewallProfile -ErrorAction Stop) { $fw += [ordered]@{ profile = "$($p.Name)"; enabled = [bool]($p.Enabled -eq $true -or "$($p.Enabled)" -eq 'True') } } } catch { Note 'security' 'NOT_AVAILABLE' 'Firewall no consultable' }
    $bl = @()
    if ($IsAdmin) {
        try { foreach ($v in Get-BitLockerVolume -ErrorAction Stop) { $bl += [ordered]@{ mount = $v.MountPoint; protection = "$($v.ProtectionStatus)"; status = "$($v.VolumeStatus)"; percent = $v.EncryptionPercentage; source = 'BitLocker' } } } catch {}
    }
    if (-not $bl.Count) {
        try {
            $sh = New-Object -ComObject Shell.Application
            foreach ($ld in (Cim Win32_LogicalDisk -filter 'DriveType=3')) {
                $val = $sh.NameSpace("$($ld.DeviceID)\").Self.ExtendedProperty('System.Volume.BitLockerProtection')
                $map = @{ 0 = 'Unencryptable'; 1 = 'On'; 2 = 'Off'; 3 = 'Encrypting'; 4 = 'Decrypting'; 5 = 'Suspended'; 6 = 'On'; 7 = 'Paused'; 8 = 'Paused' }
                if ($null -ne $val) { $bl += [ordered]@{ mount = $ld.DeviceID; protection = $map[[int]$val]; status = $null; percent = $null; source = 'Shell' } }
            }
        } catch {}
    }
    $tpm = [ordered]@{ present = $null; ready = $null; enabled = $null; version = $null }
    if ($IsAdmin) {
        try { $t = Get-Tpm -ErrorAction Stop; $tpm.present = $t.TpmPresent; $tpm.ready = $t.TpmReady; $tpm.enabled = $t.TpmEnabled } catch {}
        $w = Cim Win32_Tpm 'root\cimv2\Security\MicrosoftTpm' | Select-Object -First 1; if ($w) { $tpm.version = ($w.SpecVersion -split ',')[0].Trim() }
    }
    if ($null -eq $tpm.present -and $script:Pnp) { $tpm.present = [bool](@($script:Pnp | Where-Object { $_.Name -match 'Trusted Platform Module|TPM' }).Count); if (-not $IsAdmin) { Note 'security' 'RESTRICTED' 'Detalles del TPM requieren administrador (solo se detectó presencia)' } }
    $sb = $null
    try { $sb = $(if (Confirm-SecureBootUEFI -ErrorAction Stop) { 'On' } else { 'Off' }) } catch {
        if ($_.Exception.Message -match 'not supported|no se admite|platform') { $sb = 'Unsupported' }
        else { try { $v = (Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\SecureBoot\State' -ErrorAction Stop).UEFISecureBootEnabled; $sb = $(if ($v -eq 1) { 'On' } else { 'Off' }) } catch { if ($env:firmware_type -eq 'Legacy') { $sb = 'Unsupported' } } }
    }
    function RegVal($path, $name) { try { return (Get-ItemProperty $path -Name $name -ErrorAction Stop).$name } catch { return $null } }
    $uac = RegVal 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Policies\System' 'EnableLUA'
    $rdp = RegVal 'HKLM:\SYSTEM\CurrentControlSet\Control\Terminal Server' 'fDenyTSConnections'
    $smb1 = $null; try { $smb1 = (Get-SmbServerConfiguration -ErrorAction Stop).EnableSMB1Protocol } catch {}
    $guest = $null; try { $guest = (Get-LocalUser -Name 'Guest', 'Invitado' -ErrorAction SilentlyContinue | Where-Object { $_.Enabled }).Count -gt 0 } catch {}
    $admins = $null; try { $admins = @(Get-LocalGroupMember -SID 'S-1-5-32-544' -ErrorAction Stop).Count } catch {}
    $proxy = RegVal 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' 'ProxyEnable'
    $proxySrv = RegVal 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings' 'ProxyServer'
    $hosts = 0; try { $hosts = @(Get-Content "$env:windir\System32\drivers\etc\hosts" -ErrorAction Stop | Where-Object { $_ -match '^\s*\d' -and $_ -notmatch 'localhost' }).Count } catch {}

    # ---------------- Heurísticas (indicadores, NO son detecciones confirmadas) ----------------
    foreach ($s in $script:OsData.startup) {
        if ($s.path -and $s.path -match '\\AppData\\Local\\Temp\\|\\Users\\Public\\|\\ProgramData\\[^\\]+\.exe$') { [void]$h.Add([ordered]@{ severity = 'HIGH'; message = "Programa de inicio en ubicación inusual: $($s.name) ($($s.path))" }) }
        elseif ($s.signature -and $s.signature -notin 'Valid') { [void]$h.Add([ordered]@{ severity = 'MEDIUM'; message = "Programa de inicio sin firma válida: $($s.name) [$($s.signature)]" }) }
    }
    foreach ($p in $script:OsData.topProcesses) {
        if ($p.path -and $p.path -match '\\AppData\\Local\\Temp\\|\\Users\\Public\\') { [void]$h.Add([ordered]@{ severity = 'HIGH'; message = "Proceso activo desde carpeta temporal/pública: $($p.name) ($($p.path))" }) }
        if ($p.cpuPercent -gt 40 -and $p.name -match '^(svchost|conhost|rundll32|powershell|wscript|cscript|mshta)') { [void]$h.Add([ordered]@{ severity = 'MEDIUM'; message = "Proceso de sistema con CPU sostenida alta: $($p.name) $($p.cpuPercent)% (posible minería/abuso)" }) }
    }
    if ($proxy -eq 1) { [void]$h.Add([ordered]@{ severity = 'MEDIUM'; message = "Proxy del usuario activado: $proxySrv" }) }
    if ($hosts -gt 5) { [void]$h.Add([ordered]@{ severity = 'MEDIUM'; message = "Archivo hosts con $hosts entradas personalizadas" }) }
    if ($def.exclusionsCount -gt 3) { [void]$h.Add([ordered]@{ severity = 'MEDIUM'; message = "Defender tiene $($def.exclusionsCount) exclusiones configuradas" }) }

    [ordered]@{ antivirus = $av; defender = $def; firewall = $fw; bitlocker = $bl; tpm = $tpm; secureBoot = $sb
        uacEnabled = $(if ($null -ne $uac) { $uac -eq 1 }); rdpEnabled = $(if ($null -ne $rdp) { $rdp -eq 0 }); smb1Enabled = $smb1; guestEnabled = $guest
        localAdmins = $admins; proxyEnabled = ($proxy -eq 1); hostsEntries = $hosts; heuristics = @($h) }
}

function Get-WifiInfo {
    $w = $null
    try {
        $out = netsh wlan show interfaces 2>$null
        if ($out) {
            $ssid = ($out | Where-Object { $_ -match '^\s+SSID\s+:' } | Select-Object -First 1) -replace '^\s+SSID\s+:\s*', ''
            $sig = ($out | Where-Object { $_ -match ':\s*\d{1,3}\s?%' } | Select-Object -First 1); if ($sig -match '(\d{1,3})\s?%') { $sig = [int]$Matches[1] } else { $sig = $null }
            $radio = ($out | Where-Object { $_ -match '802\.11' } | Select-Object -First 1); if ($radio -match '(802\.11\S*)') { $radio = $Matches[1] } else { $radio = $null }
            $w = [ordered]@{ ssid = $ssid; signalPercent = $sig; radio = $radio }
        }
    } catch {}
    return $w
}
function Test-Gateway([string]$ip) {
    try { $p = New-Object Net.NetworkInformation.Ping; $r = $p.Send($ip, 1000); if ($r.Status -eq 'Success') { return [int]$r.RoundtripTime } } catch {}
    return -1
}
function Get-Network {
    Step 'Red (sin acceso a Internet)'
    $list = @()
    $wifi = Get-WifiInfo
    $cfgs = Cim Win32_NetworkAdapterConfiguration -filter 'IPEnabled=True'
    $ads = @(); try { $ads = @(Get-NetAdapter -ErrorAction Stop) } catch {}
    foreach ($a in $ads) {
        $c = $cfgs | Where-Object { $_.InterfaceIndex -eq $a.ifIndex } | Select-Object -First 1
        $isPhone = $a.InterfaceDescription -match 'Remote NDIS|RNDIS|NCM|Android|UsbNcm'
        $type = 'Other'; if ($a.PhysicalMediaType -match '802\.3' -or $a.InterfaceDescription -match 'Ethernet|GbE|Realtek PCIe|Intel.*Connection') { $type = 'Ethernet' }
        if ($a.PhysicalMediaType -match 'Native 802\.11|Wireless' -or $a.InterfaceDescription -match 'Wi-?Fi|Wireless|WLAN|802\.11') { $type = 'WiFi' }
        if ($a.InterfaceDescription -match 'Bluetooth') { $type = 'Bluetooth' }
        if ($a.Virtual -or $a.InterfaceDescription -match 'Hyper-V|VirtualBox|VMware|TAP-|WireGuard|Loopback|WAN Miniport') { $type = 'Virtual' }
        if ($isPhone) { $type = 'DroidScanLink' }
        $gw = @(); if ($c -and $c.DefaultIPGateway) { $gw = @($c.DefaultIPGateway | Where-Object { $_ -match '^\d+\.' }) }
        $lat = $null; $reach = $null
        if ($gw.Count -and -not $isPhone) { $lat = Test-Gateway $gw[0]; $reach = $lat -ge 0 }
        $list += [ordered]@{ name = $a.Name; description = $a.InterfaceDescription; status = "$($a.Status)"; linkSpeedBps = [int64]$a.ReceiveLinkSpeed; mac = $a.MacAddress; type = $type
            ipv4 = $(if ($c) { @($c.IPAddress | Where-Object { $_ -match '^\d+\.' }) } else { @() }); gateway = $gw
            dns = $(if ($c -and $c.DNSServerSearchOrder) { @($c.DNSServerSearchOrder) } else { @() }); dhcp = $(if ($c) { $c.DHCPEnabled }); dhcpServer = $(if ($c) { $c.DHCPServer })
            isDroidScanLink = $isPhone; wifi = $(if ($type -eq 'WiFi') { $wifi }); gatewayReachable = $reach; gatewayLatencyMs = $(if ($lat -ge 0) { $lat }) }
    }
    [ordered]@{ adapters = $list }
}

function Get-Devices {
    $p = $script:Pnp; if (-not $p) { $p = Cim Win32_PnPEntity }
    function Pick($cond) { @($p | Where-Object $cond | ForEach-Object { [ordered]@{ name = $_.Name; status = $_.Status; errorCode = [int]$_.ConfigManagerErrorCode } }) }
    [ordered]@{
        cameras = (Pick { $_.PNPClass -in 'Camera', 'Image' })
        audioIn = (Pick { $_.PNPClass -eq 'AudioEndpoint' -and $_.Name -match 'Micr|Mic|Input|Entrada|Line In' })
        audioOut = (Pick { $_.PNPClass -eq 'AudioEndpoint' -and $_.Name -match 'Speak|Altavo|Headphone|Auricular|Output|Salida|HDMI|Realtek|Digital' })
        bluetooth = (Pick { $_.PNPClass -eq 'Bluetooth' -and $_.Name -notmatch 'Enumerator|LE Generic|RFCOMM|Device Identification' })
        touch = [bool](@($p | Where-Object { $_.Name -match 'touch ?screen|pantalla t[aá]ctil' }).Count)
        keyboards = (Pick { $_.PNPClass -eq 'Keyboard' })
        pointing = (Pick { $_.PNPClass -eq 'Mouse' })
        usbControllers = (Pick { $_.PNPClass -eq 'USB' -and $_.Name -match 'Controller|Controlador|Host' })
    }
}

function Invoke-Collection([string]$sessionId) {
    Write-Host "`nRecopilando diagnóstico (solo lectura)..." -ForegroundColor Cyan
    $script:Lhm = Get-LhmSensors
    $script:Notes = New-Object System.Collections.ArrayList
    $t0 = Get-Date
    $d = [ordered]@{ schema = 1; agentVersion = $AgentVersion; sessionId = $sessionId; collectedAt = (Get-Date).ToString('s'); elevated = $IsAdmin; psVersion = "$($PSVersionTable.PSVersion)" }
    $d.identity = Get-Identity
    $d.cpu = Get-Cpu
    $d.memory = Get-Memory
    $d.storage = Get-Storage
    $d.gpu = Get-Gpu
    $d.battery = Get-Battery
    $d.cooling = Get-Cooling
    $script:OsData = Get-OsHealth
    $d.os = $script:OsData
    $d.security = Get-Security
    $d.network = Get-Network
    $d.devices = Get-Devices
    $d.durationSec = [int]((Get-Date) - $t0).TotalSeconds
    $d.notes = @($script:Notes)
    return $d
}

# ================================ TRANSPORTE ================================
function Http([string]$method, [string]$url, [string]$body = $null, [int]$timeout = 5000) {
    $req = [Net.HttpWebRequest]::Create($url); $req.Method = $method; $req.Timeout = $timeout; $req.ReadWriteTimeout = $timeout; $req.Proxy = $null; $req.KeepAlive = $false
    if ($null -ne $body) {
        $bytes = [Text.Encoding]::UTF8.GetBytes($body); $req.ContentType = 'application/json; charset=utf-8'; $req.ContentLength = $bytes.Length
        $st = $req.GetRequestStream(); $st.Write($bytes, 0, $bytes.Length); $st.Close()
    }
    $resp = $req.GetResponse(); $sr = New-Object IO.StreamReader($resp.GetResponseStream(), [Text.Encoding]::UTF8); $t = $sr.ReadToEnd(); $resp.Close(); return $t
}
function Find-Phone {
    $cands = New-Object System.Collections.ArrayList
    try {
        foreach ($c in Get-CimInstance Win32_NetworkAdapterConfiguration -Filter 'IPEnabled=True' -ErrorAction Stop) {
            $desc = "$($c.Description)"
            foreach ($g in @($c.DefaultIPGateway) + @($c.DHCPServer)) { if ($g -and $g -match '^\d+\.\d+\.\d+\.\d+$' -and -not $cands.Contains($g)) { if ($desc -match 'NDIS|NCM|Android') { $cands.Insert(0, $g) } else { [void]$cands.Add($g) } } }
        }
    } catch {}
    foreach ($ip in $cands) {
        try { $r = Http 'GET' "http://${ip}:$Port/api/ping" $null 1200; if ($r -match 'DroidScan') { return "http://${ip}:$Port" } } catch {}
    }
    return $null
}
function Send-ViaMtp([string]$file) {
    try {
        $sh = New-Object -ComObject Shell.Application
        $name = [IO.Path]::GetFileName($file); $base = [IO.Path]::GetFileNameWithoutExtension($file)
        foreach ($dev in @($sh.Namespace(17).Items())) {
            if ($dev.IsFileSystem) { continue }
            $df = $dev.GetFolder; if (-not $df) { continue }
            foreach ($store in @($df.Items())) {
                $sf = $store.GetFolder; if (-not $sf) { continue }
                $docs = @($sf.Items()) | Where-Object { $_.Name -eq 'Documents' } | Select-Object -First 1; if (-not $docs) { continue }
                $ds = @($docs.GetFolder.Items()) | Where-Object { $_.Name -eq 'DroidScan' } | Select-Object -First 1; if (-not $ds) { continue }
                $inbox = @($ds.GetFolder.Items()) | Where-Object { $_.Name -eq 'Inbox' } | Select-Object -First 1; if (-not $inbox) { continue }
                $target = $inbox.GetFolder
                $target.CopyHere($file, 4 + 16 + 1024)
                for ($i = 0; $i -lt 60; $i++) { Start-Sleep -Milliseconds 500; if (@($target.Items()) | Where-Object { $_.Name -eq $name -or $_.Name -eq $base }) { return $dev.Name } }
            }
        }
    } catch {}
    return $null
}

# ============================ COMANDOS INTERACTIVOS ============================
function Get-UsbSnapshot {
    @(Get-CimInstance Win32_PnPEntity -ErrorAction SilentlyContinue | Where-Object { $_.PNPDeviceID -match '^(USB|USBSTOR|HID)\\' -and $_.Present -ne $false } |
        ForEach-Object { [ordered]@{ id = $_.PNPDeviceID; name = $_.Name; status = $_.Status } })
}
function Invoke-CpuStress([int]$seconds) {
    $n = [Environment]::ProcessorCount
    $sb = { param($sec) $sha = [Security.Cryptography.SHA256]::Create(); $buf = New-Object byte[] 65536; $c = 0; $end = [DateTime]::UtcNow.AddSeconds($sec); while ([DateTime]::UtcNow -lt $end) { [void]$sha.ComputeHash($buf); $c++ }; $c }
    $pool = [runspacefactory]::CreateRunspacePool(1, $n); $pool.Open()
    $jobs = @(); for ($i = 0; $i -lt $n; $i++) { $ps = [powershell]::Create(); $ps.RunspacePool = $pool; [void]$ps.AddScript($sb).AddArgument($seconds); $jobs += @{ ps = $ps; h = $ps.BeginInvoke() } }
    $perf = @(); $temps = @(); $t0 = (Get-ThermalZones | ForEach-Object { $_.tempC } | Measure-Object -Maximum).Maximum
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end) {
        $pi = Get-CimInstance Win32_PerfFormattedData_Counters_ProcessorInformation -Filter "Name='_Total'" -ErrorAction SilentlyContinue
        if ($pi) { $perf += [int]$pi.PercentofMaximumFrequency }
        $tz = (Get-ThermalZones | ForEach-Object { $_.tempC } | Measure-Object -Maximum).Maximum; if ($tz) { $temps += $tz }
        Start-Sleep -Seconds 2
    }
    $ops = 0; foreach ($j in $jobs) { $ops += [int64](@($j.ps.EndInvoke($j.h))[0]); $j.ps.Dispose() }
    $pool.Close()
    $whea = (Events @{ LogName = 'System'; ProviderName = 'Microsoft-Windows-WHEA-Logger'; StartTime = (Get-Date).AddSeconds( - $seconds - 5) }).Count
    [ordered]@{ seconds = $seconds; threads = $n; mbPerSec = [math]::Round($ops * 64 / 1024 / $seconds, 1)
        perfPercentMin = $(if ($perf.Count) { ($perf | Measure-Object -Minimum).Minimum }); perfPercentAvg = $(if ($perf.Count) { [int]($perf | Measure-Object -Average).Average })
        tempStartC = $t0; tempMaxC = $(if ($temps.Count) { ($temps | Measure-Object -Maximum).Maximum }); wheaDuringTest = $whea }
}

# ---------- Prueba de lectura de disco: SOLO LECTURA, sin caché (FILE_FLAG_NO_BUFFERING) ----------
$DsDiskSrc = @"
using System; using System.Runtime.InteropServices; using System.Diagnostics; using System.Globalization; using System.Text;
public static class DsDisk {
  [DllImport("kernel32.dll", SetLastError=true, CharSet=CharSet.Unicode)] static extern IntPtr CreateFile(string n, uint a, uint s, IntPtr sa, uint d, uint f, IntPtr t);
  [DllImport("kernel32.dll", SetLastError=true)] static extern bool ReadFile(IntPtr h, IntPtr b, uint n, out uint r, IntPtr o);
  [DllImport("kernel32.dll", SetLastError=true)] static extern bool SetFilePointerEx(IntPtr h, long d, out long np, uint m);
  [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);
  [DllImport("kernel32.dll")] static extern IntPtr VirtualAlloc(IntPtr a, UIntPtr s, uint t, uint p);
  [DllImport("kernel32.dll")] static extern bool VirtualFree(IntPtr a, UIntPtr s, uint t);
  public static string Run(int disk, long size, int zones, int mbPerZone, int randomReads) {
    IntPtr h = CreateFile("\\\\.\\PhysicalDrive" + disk, 0x80000000, 3, IntPtr.Zero, 3, 0x20000000, IntPtr.Zero);
    if (h == new IntPtr(-1)) return "ERR:" + Marshal.GetLastWin32Error();
    const int CH = 1 << 20; IntPtr buf = VirtualAlloc(IntPtr.Zero, (UIntPtr)CH, 0x3000, 0x04);
    CultureInfo ci = CultureInfo.InvariantCulture; StringBuilder sb = new StringBuilder(); Stopwatch sw = new Stopwatch(); uint rd; long np;
    try {
      long usable = (size / CH - mbPerZone - 2) * (long)CH; if (usable < 0) usable = 0;
      for (int z = 0; z < zones; z++) {
        long off = zones > 1 ? (usable / (zones - 1)) * z : 0; off -= off % CH;
        if (!SetFilePointerEx(h, off, out np, 0)) { sb.Append("-1;"); continue; }
        long bytes = 0; sw.Reset(); sw.Start();
        for (int i = 0; i < mbPerZone; i++) { if (!ReadFile(h, buf, (uint)CH, out rd, IntPtr.Zero) || rd == 0) break; bytes += rd; }
        sw.Stop();
        sb.Append((bytes / 1048576.0 / Math.Max(sw.Elapsed.TotalSeconds, 1e-6)).ToString("F1", ci)).Append(';');
      }
      sb.Append('|');
      Random rnd = new Random(7); long blocks = size / 4096 - 2; double tot = 0, max = 0; int ok = 0;
      for (int i = 0; i < randomReads && blocks > 0; i++) {
        long off = (long)(rnd.NextDouble() * blocks) * 4096;
        sw.Reset(); sw.Start();
        if (SetFilePointerEx(h, off, out np, 0) && ReadFile(h, buf, 4096, out rd, IntPtr.Zero)) { sw.Stop(); double ms = sw.Elapsed.TotalMilliseconds; tot += ms; if (ms > max) max = ms; ok++; }
      }
      sb.Append((ok > 0 ? tot / ok : -1).ToString("F2", ci)).Append(';').Append(max.ToString("F1", ci));
    } finally { VirtualFree(buf, UIntPtr.Zero, 0x8000); CloseHandle(h); }
    return sb.ToString();
  }
}
"@
function Invoke-DiskRead {
    if (-not $IsAdmin) { return [ordered]@{ restricted = $true; disks = @() } }
    if (-not ('DsDisk' -as [type])) { Add-Type -TypeDefinition $DsDiskSrc -Language CSharp }
    $out = @()
    foreach ($pd in @(Get-PhysicalDisk -ErrorAction SilentlyContinue | Where-Object { "$($_.BusType)" -notin 'USB', 'SD', 'MMC' })) {
        $n = [int]$pd.DeviceId
        $wd = Get-CimInstance Win32_DiskDrive -Filter "Index=$n" -ErrorAction SilentlyContinue | Select-Object -First 1
        $size = [int64]$pd.Size; if ($wd -and $wd.Size) { $size = [math]::Min($size, [int64]$wd.Size) }
        $media = "$($pd.MediaType)"; if ("$($pd.BusType)" -eq 'NVMe') { $media = 'SSD' }
        $item = [ordered]@{ number = $n; model = $pd.FriendlyName; mediaType = $media; busType = "$($pd.BusType)"; zonesMBs = @(); avgMBs = $null; minMBs = $null; latencyAvgMs = $null; latencyMaxMs = $null; error = $null }
        Write-Host "    Leyendo disco $n ($($pd.FriendlyName))..." -ForegroundColor Yellow
        $mb = 64; if ($media -eq 'HDD') { $mb = 48 }
        $r = [DsDisk]::Run($n, $size, 12, $mb, 200)
        if ($r.StartsWith('ERR:')) { $item.error = "Win32 error $($r.Substring(4))" } else {
            $parts = $r.Split('|'); $z = @($parts[0].Split(';') | Where-Object { $_ -ne '' } | ForEach-Object { [double]::Parse($_, [Globalization.CultureInfo]::InvariantCulture) } | Where-Object { $_ -ge 0 })
            $lat = $parts[1].Split(';')
            $item.zonesMBs = $z
            if ($z.Count) { $item.avgMBs = [math]::Round(($z | Measure-Object -Average).Average, 1); $item.minMBs = ($z | Measure-Object -Minimum).Minimum }
            $item.latencyAvgMs = [double]::Parse($lat[0], [Globalization.CultureInfo]::InvariantCulture); $item.latencyMaxMs = [double]::Parse($lat[1], [Globalization.CultureInfo]::InvariantCulture)
        }
        $out += $item
    }
    return [ordered]@{ restricted = $false; disks = $out }
}

# ---------- Autonomía real de batería ----------
function Get-BatSample {
    $bs = Get-CimInstance -Namespace root\wmi -ClassName BatteryStatus -ErrorAction SilentlyContinue | Select-Object -First 1
    $b = Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $b) { return $null }
    $ac = $null; if ($bs) { $ac = [bool]$bs.PowerOnline } else { $ac = @(2, 6, 7, 8, 9) -contains [int]$b.BatteryStatus }
    [ordered]@{ t = Get-Date; pct = [int]$b.EstimatedChargeRemaining; ac = $ac
        rate = $(if ($bs -and $bs.DischargeRate -gt 0) { [int]$bs.DischargeRate }); cap = $(if ($bs -and $bs.RemainingCapacity -gt 0) { [int]$bs.RemainingCapacity })
        mv = $(if ($bs -and $bs.Voltage -gt 0) { [int]$bs.Voltage }); charge = $(if ($bs -and $bs.ChargeRate -gt 0) { [int]$bs.ChargeRate }) }
}
function Invoke-BatteryRuntime([int]$seconds) {
    $s0 = Get-BatSample
    if (-not $s0) { return [ordered]@{ batteryPresent = $false } }
    Write-Host '    DESCONECTE EL CARGADOR ahora (espera hasta 45 s)...' -ForegroundColor Yellow
    for ($i = 0; $i -lt 45 -and $s0.ac; $i++) { Start-Sleep -Seconds 1; $s0 = Get-BatSample }
    if ($s0.ac) { return [ordered]@{ batteryPresent = $true; unplugged = $false } }
    $full = $null; $fc = Get-CimInstance -Namespace root\wmi -ClassName BatteryFullChargedCapacity -ErrorAction SilentlyContinue | Select-Object -First 1; if ($fc) { $full = [int]$fc.FullChargedCapacity }
    Write-Host "    Midiendo consumo durante $seconds s (no use el equipo)..." -ForegroundColor Yellow
    $samples = @($s0); $drops = 0; $minMv = $s0.mv; $interrupted = $false
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end) {
        Start-Sleep -Seconds 5
        $s = Get-BatSample; if (-not $s) { break }
        if ($s.ac) { $interrupted = $true; break }
        $prev = $samples[-1]
        if (($prev.pct - $s.pct) -ge 5) { $drops++ }
        if ($prev.mv -and $s.mv -and ($s.mv -lt $prev.mv * 0.9)) { $drops++ }
        if ($s.mv -and (-not $minMv -or $s.mv -lt $minMv)) { $minMv = $s.mv }
        $samples += $s
    }
    $last = $samples[-1]; $secs = ($last.t - $s0.t).TotalSeconds
    $rates = @($samples | Where-Object { $_.rate } | ForEach-Object { $_.rate })
    $avg = $null; $method = 'DischargeRate'
    if ($rates.Count) { $avg = ($rates | Measure-Object -Average).Average }
    elseif ($s0.cap -and $last.cap -and $secs -gt 30 -and $s0.cap -gt $last.cap) { $avg = ($s0.cap - $last.cap) * 3600 / $secs; $method = 'RemainingCapacity' }
    $estNow = $null; $estFull = $null
    if ($avg -and $avg -gt 0) {
        if ($last.cap) { $estNow = $last.cap / $avg * 60 }
        if ($full) { $estFull = $full / $avg * 60 }
    } elseif ($secs -gt 30 -and $s0.pct -gt $last.pct) {
        $pctPerMin = ($s0.pct - $last.pct) / ($secs / 60); $estFull = 100 / $pctPerMin; $estNow = $last.pct / $pctPerMin; $method = 'Percent'
    }
    Write-Host '    VUELVA A CONECTAR EL CARGADOR (espera hasta 45 s)...' -ForegroundColor Yellow
    $re = $false; $chargeRate = $null
    for ($i = 0; $i -lt 45; $i++) { Start-Sleep -Seconds 1; $s = Get-BatSample; if ($s -and $s.ac) { $re = $true; Start-Sleep -Seconds 4; $s = Get-BatSample; $chargeRate = $s.charge; break } }
    [ordered]@{ batteryPresent = $true; unplugged = $true; interrupted = $interrupted; seconds = [int]$secs; method = $method
        avgDischargeMw = $(if ($avg) { [int]$avg }); startPct = $s0.pct; endPct = $last.pct; remainingMWh = $last.cap; fullChargeMWh = $full
        estRuntimeMin = $(if ($estNow) { [math]::Round($estNow, 0) }); estFullRuntimeMin = $(if ($estFull) { [math]::Round($estFull, 0) })
        suddenDrops = $drops; minVoltageMv = $minMv; chargeReconnected = $re; chargeRateMw = $chargeRate }
}
function Invoke-AgentCommand($c, [string]$base, [string]$sessionId) {
    $r = [ordered]@{ requestId = $c.requestId; cmd = $c.cmd; ok = $true; message = $null; data = $null }
    Write-Host ("  [teléfono] comando: " + $c.cmd) -ForegroundColor Magenta
    try {
        switch ($c.cmd) {
            'open_tests' { Start-Process "$base/tests"; $r.message = 'Página de pruebas abierta en el navegador' }
            'speaker_tts' {
                Add-Type -AssemblyName System.Speech
                $sp = New-Object System.Speech.Synthesis.SpeechSynthesizer; $sp.Volume = 100
                $sp.Speak('Prueba de altavoces de DroidScan. Uno, dos, tres. Speaker test.'); $sp.Dispose()
                $r.data = [ordered]@{ outputs = (Get-Devices).audioOut }
            }
            'open_camera' { Start-Process 'microsoft.windows.camera:'; $r.data = [ordered]@{ cameras = (Get-Devices).cameras } }
            'open_mic' { Start-Process 'ms-settings:sound'; $r.data = [ordered]@{ inputs = (Get-Devices).audioIn }; $r.message = 'Hable cerca del equipo y observe la barra "Probar micrófono"' }
            'usb_snapshot' { $r.data = [ordered]@{ devices = @(Get-UsbSnapshot) } }
            'network_test' { $r.data = Get-Network }
            'bluetooth_status' {
                $svc = Get-Service bthserv -ErrorAction SilentlyContinue
                $r.data = [ordered]@{ radios = (Get-Devices).bluetooth; service = $(if ($svc) { "$($svc.Status)" }) }
            }
            'fans_info' { $script:Lhm = Get-LhmSensors; $r.data = Get-Cooling }
            'charger_watch' {
                $sec = 30; if ($c.args -and $c.args.seconds) { $sec = [int]$c.args.seconds }
                $samples = @(); $prev = $null; $trans = 0
                Write-Host "    Desconecte y vuelva a conectar el cargador durante los próximos $sec s" -ForegroundColor Yellow
                for ($i = 0; $i -lt $sec; $i++) {
                    $bs = Get-CimInstance -Namespace root\wmi -ClassName BatteryStatus -ErrorAction SilentlyContinue | Select-Object -First 1
                    $ac = $null; if ($bs) { $ac = [bool]$bs.PowerOnline } else { $b = Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue | Select-Object -First 1; if ($b) { $ac = @(2, 6, 7, 8, 9) -contains [int]$b.BatteryStatus } }
                    if ($null -ne $prev -and $ac -ne $prev) { $trans++ }; $prev = $ac; $samples += $ac
                    Start-Sleep -Seconds 1
                }
                $r.data = [ordered]@{ sawAc = ($samples -contains $true); sawBattery = ($samples -contains $false); transitions = $trans; batteryPresent = [bool](Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue) }
            }
            'cpu_stress' { $sec = 30; if ($c.args -and $c.args.seconds) { $sec = [int]$c.args.seconds }; Write-Host "    Prueba de estrés de CPU autorizada ($sec s)..." -ForegroundColor Yellow; $r.data = Invoke-CpuStress $sec }
            'sfc_verify' {
                if (-not $IsAdmin) { $r.ok = $false; $r.message = 'RESTRICTED: requiere administrador'; break }
                Write-Host '    SFC /VERIFYONLY autorizado (puede tardar 10-20 min, solo verifica, no repara)...' -ForegroundColor Yellow
                $tmp = Join-Path $env:TEMP ("DroidScan_sfc_{0}.txt" -f [guid]::NewGuid().ToString('N'))
                $p = Start-Process -FilePath "$env:windir\System32\sfc.exe" -ArgumentList '/verifyonly' -NoNewWindow -Wait -PassThru -RedirectStandardOutput $tmp
                $txt = ''; try { $txt = [IO.File]::ReadAllText($tmp, [Text.Encoding]::Unicode) -replace "`0", '' } catch {}
                Remove-Item $tmp -Force -ErrorAction SilentlyContinue
                $viol = $null
                if ($txt -match 'did not find any integrity violations|no encontr\S* ninguna infracci') { $viol = $false } elseif ($txt -match 'found integrity violations|encontr\S* infracciones') { $viol = $true }
                $r.data = [ordered]@{ exitCode = $p.ExitCode; violationsFound = $viol; tail = (($txt -split "`r?`n" | Where-Object { $_.Trim() }) | Select-Object -Last 4) -join ' ' }
            }
            'disk_read' {
                $r.data = Invoke-DiskRead
                if ($r.data.restricted) { $r.ok = $false; $r.message = 'RESTRICTED: requiere administrador' }
            }
            'battery_runtime' { $sec = 180; if ($c.args -and $c.args.seconds) { $sec = [int]$c.args.seconds }; $r.data = Invoke-BatteryRuntime $sec }
            'rescan' { $d = Invoke-Collection $sessionId; [void](Http 'POST' "$base/api/diagnostic" ($d | ConvertTo-Json -Depth 10 -Compress) 30000); $r.message = 'Diagnóstico actualizado' }
            'finish' { $r.message = 'Agente finalizado' }
            default { $r.ok = $false; $r.message = "Comando desconocido: $($c.cmd)" }
        }
    } catch { $r.ok = $false; $r.message = $_.Exception.Message }
    return $r
}
function Start-CommandLoop([string]$base, [string]$sessionId) {
    Write-Host "`nConectado al teléfono. Las pruebas físicas se controlan desde DroidScan (no cierre esta ventana)." -ForegroundColor Green
    $deadline = (Get-Date).AddMinutes(60); $fails = 0
    while ((Get-Date) -lt $deadline) {
        $c = $null
        try { $c = (Http 'GET' "$base/api/agent/command?session=$sessionId" $null 4000) | ConvertFrom-Json; $fails = 0 }
        catch { $fails++; if ($fails -gt 15) { $nb = Find-Phone; if ($nb) { $base = $nb; $fails = 0 } elseif ($fails -gt 90) { break } }; Start-Sleep -Seconds 2; continue }
        if (-not $c -or $c.cmd -eq 'none') { Start-Sleep -Milliseconds 800; continue }
        $res = Invoke-AgentCommand $c $base $sessionId
        try { [void](Http 'POST' "$base/api/agent/result" ($res | ConvertTo-Json -Depth 8 -Compress) 10000) } catch {}
        if ($c.cmd -eq 'finish') { break }
    }
}

# ==================================== MAIN ====================================
Clear-Host
Write-Host '=====================================================' -ForegroundColor Cyan
Write-Host "  DroidScan Agent $AgentVersion  -  diagnóstico de solo lectura" -ForegroundColor Cyan
Write-Host '=====================================================' -ForegroundColor Cyan
if ($IsAdmin) { Write-Host 'Modo: Administrador (diagnóstico completo)' -ForegroundColor Green } else { Write-Host 'Modo: Limitado (sin administrador)' -ForegroundColor Yellow }
Write-Host 'Consejo: active ahora "Anclaje USB" en el teléfono para pruebas interactivas.' -ForegroundColor Yellow

$sid = 'DS-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + ([guid]::NewGuid().ToString('N').Substring(0, 4).ToUpper())
$diag = Invoke-Collection $sid
$json = $diag | ConvertTo-Json -Depth 10 -Compress
$tmpFile = Join-Path $env:TEMP "DroidScan_$sid.json"
[IO.File]::WriteAllText($tmpFile, $json, (New-Object Text.UTF8Encoding($false)))
Write-Host ("`nDiagnóstico recopilado en {0} s ({1:N0} KB)." -f $diag.durationSec, ($json.Length / 1KB)) -ForegroundColor Green

$sent = $false; $base = $null
for ($i = 0; $i -lt 3 -and -not $sent; $i++) {
    $base = Find-Phone
    if ($base) { try { [void](Http 'POST' "$base/api/diagnostic" $json 30000); $sent = $true; Write-Host "Enviado al teléfono por Anclaje USB ($base)." -ForegroundColor Green } catch {} }
    if (-not $sent) { Start-Sleep -Seconds 2 }
}
if (-not $sent) {
    Write-Host 'Anclaje USB no detectado. Intentando enviar por Transferencia de archivos (MTP)...' -ForegroundColor Yellow
    $dev = Send-ViaMtp $tmpFile
    if ($dev) { $sent = $true; Write-Host "Enviado por MTP a '$dev' (Documents\DroidScan\Inbox)." -ForegroundColor Green }
}
if (-not $sent) {
    Write-Host 'Esperando conexión con el teléfono (active Anclaje USB o Transferencia de archivos). Ctrl+C para cancelar.' -ForegroundColor Yellow
    $until = (Get-Date).AddMinutes(5)
    while (-not $sent -and (Get-Date) -lt $until) {
        $base = Find-Phone
        if ($base) { try { [void](Http 'POST' "$base/api/diagnostic" $json 30000); $sent = $true } catch {} }
        if (-not $sent) { $dev = Send-ViaMtp $tmpFile; if ($dev) { $sent = $true } }
        if (-not $sent) { Start-Sleep -Seconds 3 }
    }
}
if ($sent) {
    Remove-Item $tmpFile -Force -ErrorAction SilentlyContinue
    if ($base) { Start-CommandLoop $base $sid }
    Write-Host "`nDroidScan terminó. No se dejaron cambios en el equipo." -ForegroundColor Green
    Start-Sleep -Seconds 4
} else {
    Write-Host "`nNo se pudo contactar al teléfono. El resultado quedó en:`n  $tmpFile`nCópielo manualmente a Documents\DroidScan\Inbox del teléfono y bórrelo después." -ForegroundColor Red
    Read-Host 'Pulse Enter para salir'
}
