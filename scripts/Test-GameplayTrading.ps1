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

$commands=@('/gamemode survival',
 '/time set noon',
 '/weather clear',
 '/gamerule doMobSpawning false',
 '/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:stone 5',
 '/item replace entity @s hotbar.1 with minecraft:fletching_table',
 '/item replace entity @s hotbar.2 with minecraft:villager_spawn_egg',
 '/item replace entity @s hotbar.3 with minecraft:oak_fence',
 '/item replace entity @s hotbar.6 with minecraft:emerald 24',
 '/item replace entity @s hotbar.7 with minecraft:stick 64',
 '/item replace entity @s hotbar.8 with minecraft:gravel 32')
Invoke-MineComeGameplayScenario -Phase trading -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages stall,offers,paid -ResumeStages reopened,closed -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Fixture.images[1].metadata.screen_kind -cne 'MerchantScreen' -or $Fixture.images[2].metadata.screen -ne 0 -or
    $Blocks.egg_uses -ne 1 -or $Blocks.mob_interactions -ne 1 -or $Blocks.mob_refusals -or
    !$Checks.fletcher -or !$Checks.id -or $Checks.offers -ne 2 -or $Checks.uses -ne 0 -or
    !$Checks.funded -or $Checks.item -cnotin 'arrow','flint','emerald' -or $Checks.quantity -lt 1 -or
    $Checks.sales -ne 1 -or $Checks.experience -lt 1 -or !$Checks.returned_change -or $Checks.cancelled){
    throw 'Villager job, payment, sale, experience or change differs.'
 }
 Write-Output "TRADING_SALE item=$($Checks.item) amount=$($Checks.quantity) double=$($Checks.two_inputs) xp=$($Checks.experience)"
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 $before=$First.fixture.checks
 if($Fixture.images[0].metadata.screen_kind -cne 'MerchantScreen' -or $Fixture.images[1].metadata.screen -ne 0 -or
    $Blocks.egg_uses -or $Blocks.mob_interactions -ne 1 -or $Blocks.mob_refusals -or
    !$Checks.fletcher -or $Checks.id -cne $before.id -or $Checks.offers -ne 2 -or $Checks.uses -ne 1 -or
    !$Checks.funded -or !$Checks.returned_change -or !$Checks.cancelled -or $Checks.item -ceq $before.item -or
    $Checks.sales -ne $before.sales -or $Checks.experience -ne $before.experience -or $Checks.stock -cne $before.stock){
    throw 'Reopened merchant identity, saved offers, currency or cancelled trade differs.'
 }
}
