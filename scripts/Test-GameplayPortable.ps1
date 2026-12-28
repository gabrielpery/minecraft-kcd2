# Real Minecraft storage access and Survival transport through an actual save.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Portable storage check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Assert-MineComeStorageImage($Frame){
 $menu=switch($Frame.stage){
  {$_ -in 'banked','shared'} {'GenericContainerScreen';break}
  {$_ -in 'filled','contents'} {'ShulkerBoxScreen';break}
  default {'none'}
 }
 $count=switch($Frame.stage){
  {$_ -in 'pair','banked','packed'} {2;break}
  'stacked' {4;break}
  default {3}
 }
 if($Frame.world_pixels -lt 1000 -or $Frame.metadata.rendered_world_blocks -ne $count -or $Frame.metadata.screen_kind -cne $menu){
  throw "Unexpected owner, geometry or screen at $($Frame.stage)."
 }
}
$commands=@('/gamemode survival',
 '/item replace entity @s hotbar.0 with minecraft:ender_chest 2',
 '/item replace entity @s hotbar.1 with minecraft:cyan_shulker_box',
 '/item replace entity @s hotbar.2 with minecraft:diamond 7',
 '/item replace entity @s hotbar.3 with minecraft:emerald 16',
 '/item replace entity @s hotbar.4 with minecraft:diamond_pickaxe',
 '/item replace entity @s hotbar.5 with minecraft:shulker_box')
Invoke-MineComeGameplayScenario -Phase portable -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages @('pair','banked','cyan','filled','packed') -ResumeStages @('moved','contents','shared','stacked') -Verify {
 param($s,$f,$checks,$b,$folder)
 if(!$checks.nesting_refused -or $checks.banked.stored -ne 7 -or $checks.filled.source -ne 16 -or
    $checks.mine.mined -ne 1 -or $checks.packed.owned -ne 2 -or $checks.packed.wear -ne 1 -or
    $checks.packed.packed -ne 16 -or $checks.packed.stored -ne 7 -or $checks.packed.drops -ne 0 -or
    $b.ender_chest_opens -ne 1 -or $b.shulker_opens -ne 1){throw 'Storage packing, deposit or pickup differs.'}
 foreach($frame in $f.images){Assert-MineComeStorageImage $frame}
 Write-Output 'PORTABLE_PACKED_PASS ender_diamonds=7 emeralds_in_item=16 nesting_refused=true'
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 if($checks.start.packed -ne 16 -or $checks.start.stored -ne 7 -or $checks.placed.moved -ne 16 -or
    $checks.shared.stored -ne 7 -or $checks.withdrawn.moved -ne 0 -or $checks.reclaimed.stored -ne 0 -or
    $checks.blocked.diamonds -ne 7 -or $checks.blocked.emeralds -ne 16 -or $checks.blocked.owned -ne 4 -or
    $b.ender_chest_opens -ne 1 -or $b.shulker_opens -ne 1 -or $b.last_result -cne 'chest_lid_blocked'){
  throw 'Reopened storage identity, transfer or lid obstruction differs.'
 }
 foreach($frame in $f.images){Assert-MineComeStorageImage $frame}
 Write-Output 'PORTABLE_RECOVERY_PASS diamonds=7 emeralds=16 shared=true blocked_lid=true'
}
