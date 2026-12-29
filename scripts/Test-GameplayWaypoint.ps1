# Waypoint navigation, saved destinations and changed construction.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Waypoint check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/item replace entity @s hotbar.0 with minecraft:stone','/minecome mark Home',
 '/minecome ground 2 0','/minecome mark quarry','/minecome mark HOME','/minecome track home',
 '/minecome visit HoMe','/minecome untrack','/minecome ground -2 1','/minecome mark mill','/minecome track quarry')
$again=@('/minecome marks','/minecome track home','/minecome visit home','/minecome visit quarry','/minecome back',
 '/minecome unmark home','/minecome visit home','/minecome ground 0 0','/minecome visit quarry','/minecome visit mill')

function Assert-Guide($Session,[int]$Trips,[int]$Denied,[string[]]$Visible){
 $m=$Session.movement
 if($Session.waypoint_frames -lt 3 -or $m.travel_pending -or $m.travel_confirmed_epoch -ne $Trips -or
    $m.arrival_ack_epoch -ne $Trips -or $m.departure_ack_epoch -ne $Trips -or $m.command_travels -ne $Trips -or
    $m.command_refusals -ne $Denied -or !$m.resume_checkpoint_present -or !$m.client_collision_released -or !$m.server_collision_released){
  throw 'Waypoint HUD or command trip acknowledgements differ.'
 }
 foreach($image in $Session.fixture.images){
  if($image.stage -cin $Visible){
   if($image.guide_pixels -lt 80){throw "Missing guide at $($image.stage)."}
  }elseif($image.guide_pixels -ne 0){throw "Guide left on screen at $($image.stage)."}
 }
}
function Assert-Mill($Point){
 if([math]::Abs($Point.x+1.5) -gt .002 -or [math]::Abs($Point.y-64.1175) -gt .002 -or [math]::Abs($Point.z-1.5) -gt .002){
  throw 'Saved mark lost its fractional ground height.'
 }
}
function Assert-WaypointFeedback($Folder,[string[]]$Messages){
 $log=[IO.File]::ReadAllText((Join-Path $Folder 'client.log'))
 foreach($message in $Messages){if(!$log.Contains($message)){throw "Missing waypoint feedback $message"}}
}
Invoke-MineComeGameplayScenario -Phase waypoint -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages tracking,inventory,arrived,cleared,saved -ResumeStages reloaded,denied,final -ResumeCommands $again -Verify {
 param($s,$f,$checks,$b,$folder)
 Assert-Guide $s 3 0 @('tracking','arrived','saved')
 Assert-Mill $checks.saved
 Assert-WaypointFeedback $folder @('Marked home at ','Already marked.','Waypoint guide off.','Tracking quarry at ')
 if($b.places -ne 2 -or $b.owned_count -ne 2 -or $b.breaks -or $checks.duplicate.places -ne 2 -or
    $checks.tracking.guide -cnotlike 'home *' -or $checks.inventory.guide -or $checks.arrived.guide -cnotlike 'home *Here' -or
    $checks.cleared.guide -or $checks.saved.places -ne 3 -or !$checks.saved.obstructed -or
    $checks.saved.guide -cnotlike 'quarry *' -or $f.images[1].metadata.state -cne 'inventory'){
  throw 'Duplicate, guide state, obstruction or saved destinations differ.'
 }
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 Assert-Guide $s 5 1 @('denied')
 foreach($p in $checks.reloaded,$checks.returned,$checks.final){Assert-Mill $p}
 Assert-WaypointFeedback $folder @('home, mill, quarry','obstructed, unsafe or unloaded','Removed waypoint home.','Unknown waypoint.')
 if($checks.reloaded.places -ne 3 -or $checks.reloaded.guide -or !$checks.denied.obstructed -or
    $checks.denied.trips -ne 1 -or $checks.denied.refused -ne 1 -or $checks.denied.guide -cnotlike 'home *Here' -or
    $checks.removed.places -ne 2 -or $checks.removed.guide -or $checks.missing.trips -ne 2 -or
    $checks.open.obstructed -or $checks.open.trips -ne 4 -or $checks.final.places -ne 2 -or
    $b.breaks -ne 1 -or $b.places -or $b.owned_count -ne 1 -or $b.blocks[0].x -ne 3){
  throw 'Waypoint reload, obstruction, removal, safe return or second visit differs.'
 }
}
