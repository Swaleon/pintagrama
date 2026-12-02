# Generates the synthetic dataset and trains the compact model, at low priority so the machine stays usable.
#   powershell -File run_all.ps1 [-Count 150] [-Data C:\pintagrama-tools\synthetic\v1] [-Run C:\pintagrama-tools\compact\run1] [-Threads 3]
# Resumable: finished mixes are skipped and training resumes from <Run>\last.pt.
param(
    [int]$Count = 150,
    [string]$Data = "C:\pintagrama-tools\synthetic\v1",
    [string]$Run = "C:\pintagrama-tools\compact\run1",
    [int]$Threads = 3
)
(Get-Process -Id $PID).PriorityClass = 'BelowNormal'
$root = Resolve-Path "$PSScriptRoot\..\.."
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot"
$env:GRADLE_USER_HOME = "C:\gradle-home"
$env:PINTASYNTH_GRADLE = "$env:USERPROFILE\Downloads\gradle-dl\x\gradle-8.9\bin\gradle.bat"
$env:PINTASYNTH_PROJECT = "C:\pintagrama"
$env:PINTABENCH_GRADLE_ARGS = '--no-daemon -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.jvmargs=-Xmx800m --max-workers=1'
$env:OMP_NUM_THREADS = "$Threads"
$env:MKL_NUM_THREADS = "$Threads"
New-Item -ItemType Directory -Force $Run | Out-Null
$py = "C:\pintagrama\tools\separation-server\.venv311\Scripts\python.exe"
Set-Location "$root\tools\synthetic-data"
& $py make_dataset.py --count $Count --out $Data
if ($LASTEXITCODE -ne 0) { "fallo al generar los datos" | Tee-Object "$Run\log.txt" -Append; exit 1 }
Set-Location "$root\tools\compact-model"
& $py -u train.py --data $Data --out $Run 2>&1 | Tee-Object "$Run\log.txt" -Append
