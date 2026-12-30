# Real crossbow and target with a deterministic, standalone projectile responder.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Piercing check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@(
 $slot=0
 foreach($level in 1,4,2){
  '/item replace entity @s hotbar.'+$slot+' with minecraft:crossbow[enchantments={levels:{"minecraft:piercing":'+$level+'}},charged_projectiles=[{id:"minecraft:arrow",count:1}]]'
  $slot++
 }
 '/item replace entity @s hotbar.3 with minecraft:stone'
 '/item replace entity @s hotbar.4 with minecraft:target'
)
Invoke-MineComeGameplayScenario -Phase piercing -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands -Stages ready,scenery,wall -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $p=$Session.combat.projectiles;$bow=$Blocks.ranged_use
 if(!$Session.new_world -or !$Session.standalone -or !$Session.combat_enabled -or !$Session.combat.standalone -or
    !$p.enabled -or !$p.cleanup_complete -or $p.pending -or $p.rejected -or $p.invalid_launches -or
    $p.crossbow_arrows -ne 3 -or $p.piercing_arrows -ne 3 -or $p.piercing_hits -ne 6 -or $p.piercing_batches -ne 4 -or
    $p.piercing_continued -ne 1 -or $p.traces -ne 4 -or $p.clear_segments -ne 3 -or $p.scenery_hits -ne 1 -or
    $p.piercing_completed_moves -ne 1 -or $p.rendered_intermediate_samples -lt 1 -or $p.rendered_landing_samples -lt 1 -or
    $p.impacts -ne 6 -or $p.actor_hits -ne 6 -or $p.removed_on_stop -or $p.damage -le 0 -or $p.native_damage -le 0 -or
    $Blocks.places -ne 2 -or $Blocks.ground_places -ne 1 -or $Blocks.breaks -or $Blocks.owned_count -ne 2 -or
    !$bow.enabled -or $bow.crossbow_fires -ne 3 -or $bow.unsupported -or $bow.rejected -or $bow.projectiles_created_directly -or
    $bow.held -or $bow.active -or $bow.crossbow_fire_pending){
  throw 'Piercing fixture did not deliver three vanilla arrows, four batches, six hits and two walls.'
 }
 $done=$Checks.wall;$proof=$done.peer
 if(($Checks.PSObject.Properties.Name -join ',') -cne 'ready,limit,scenery,wall' -or
    $Checks.ready.loaded -ne 7 -or $Checks.limit.loaded -ne 6 -or $Checks.scenery.loaded -ne 4 -or $done.loaded -ne 0 -or
    $Checks.limit.arrow_x.Count -or $Checks.limit.peer.hits -ne 2 -or $Checks.scenery.arrow_x.Count -ne 1 -or
    $Checks.scenery.peer.hits -ne 5 -or $done.uses -ne 3 -or $done.hits -ne 1 -or $done.peak_power -lt 1 -or $done.power -ne 0 -or
    $done.local_arrows -ne 2 -or $done.arrow_x.Count -ne 2 -or [Math]::Abs($done.arrow_x[0]-1.95) -gt .1 -or
    [Math]::Abs($done.arrow_x[1]-5.45) -gt .25 -or !$proof.synthetic_host -or $proof.launches -ne 3 -or
    $proof.traces -ne 4 -or $proof.impacts -ne 4 -or ($proof.ids -join ',') -cne '1,2,4,5,6,7' -or
    ($proof.segments.result -join ',') -cne 'clear,clear,scenery,clear' -or
    ($proof.segments.profile -join ',') -cne 'pierce1,pierce4,pierce4,pierce2'){
  throw 'Arrow strength, contact order, scenery or vanilla target differed.'
 }
 Write-Output "PIERCING_SHOTS shots=$($done.uses) actors=$($proof.ids -join ',') target_power=$($done.peak_power) arrow_x=$($done.arrow_x -join ',') live_kcd=false"
}
