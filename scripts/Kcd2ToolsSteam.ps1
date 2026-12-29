#Requires -Version 7.0
# SteamAPI_Init requires a running Steam client in the same user context.
# https://partner.steamgames.com/doc/sdk/api
# The installed client's ActiveProcess is only a local readiness hint.
# Do not expose account identifiers or change login state.
function Get-MineComeSteamStatus([int[]]$Processes,[int]$ClientPid,[bool]$Active){
 if(!$Processes.Count){return 'stopped'}
 if($ClientPid -gt 0 -and $Processes -contains $ClientPid -and $Active){return 'ready'}
 return 'starting'
}

function Get-MineComeSteamClient {
 $session=[Diagnostics.Process]::GetCurrentProcess().SessionId
 $clients=@(Get-Process -Name steam -ErrorAction SilentlyContinue | Where-Object SessionId -eq $session | Select-Object -ExpandProperty Id)
 $key='HKCU:\Software\Valve\Steam\ActiveProcess'
 $clientId=Get-ItemPropertyValue -LiteralPath $key -Name pid -ErrorAction SilentlyContinue
 $active=[bool](Get-ItemPropertyValue -LiteralPath $key -Name ActiveUser -ErrorAction SilentlyContinue)
 Get-MineComeSteamStatus $clients ([int]$clientId) $active
}

function Update-MineComeSteamWait([string]$Status,[long]$Now,[long]$Since){
 if($Status -ne 'ready'){return -1L}
 if($Since -lt 0){return $Now}
 return $Since
}

function Wait-MineComeToolsSteam {
 $status=Get-MineComeSteamClient
 if($status -eq 'ready'){return}
 if($status -eq 'stopped'){Write-Host 'Open Steam. MineCome will continue automatically once Steam is ready.'}
 else{Write-Host 'Waiting for Steam. If it asks you to sign in, finish in Steam and MineCome will continue.'}
 $timer=[Diagnostics.Stopwatch]::StartNew()
 $since=-1L
 while($timer.ElapsedMilliseconds -lt 120000){
  Start-Sleep -Milliseconds 500
  $state=Get-MineComeSteamClient
  $now=$timer.ElapsedMilliseconds
  $since=Update-MineComeSteamWait $state $now $since
  if($since -ge 0 -and $now-$since -ge 1500){return}
 }
 throw 'Steam did not finish starting. Check the Steam desktop client and sign in before starting MineCome again.'
}

function Test-MineComeToolsSteamFailure([string]$GameLog,[datetime]$Start){
 # Ignore an old log left by another test or the previous Play session.
 try{
  $file=Get-Item -LiteralPath $GameLog -ErrorAction Stop
  if($file.LastWriteTimeUtc -lt $Start){return $false}
  return [bool](Get-Content -LiteralPath $file.FullName -Tail 80 -ErrorAction Stop |
   Where-Object {$_ -match '^(?:\[Warning\]\s*)?License not verified - No SteamApps\s*$'} |
   Select-Object -First 1)
 }catch{return $false}
}
