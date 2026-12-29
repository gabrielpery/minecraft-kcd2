[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival','/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:stone 3',
 '/item replace entity @s hotbar.1 with minecraft:stone_slab',
 '/item replace entity @s inventory.0 with minecraft:stone_slab 7',
 '/gamemode creative','/clear @s','/give @s minecraft:stone 2304',
 '/item replace entity @s inventory.0 with minecraft:air')
Invoke-MineComeGameplayScenario -Phase pick -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages slab,created -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 $keys=$Session.item_keys
 if($Blocks.places -ne 2 -or $Blocks.breaks -ne 0 -or !$Checks.survival_missing_unchanged -or
    $Checks.server_slab_count -ne 7 -or $Checks.full_stones -ne 2304 -or
    $Checks.preserved_stones -ne 2240 -or $Checks.creative_slabs -ne 1 -or
    $keys.pick_hotbar -ne 1 -or $keys.pick_inventory -ne 1 -or $keys.pick_missing -ne 1 -or
    $keys.pick_misses -ne 1 -or $keys.pick_created -ne 1 -or $keys.pick_full -ne 1 -or
    $keys.blocked -ne 1 -or $keys.single_drops -ne 0 -or $keys.stack_drops -ne 0){
    throw 'Pick Block selection, storage, occlusion or item conservation differed.'
 }
}
