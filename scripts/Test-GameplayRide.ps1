[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[switch]$Edge)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Gameplay check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival',
 '/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:redstone_block',
 '/item replace entity @s hotbar.1 with minecraft:stone',
 '/item replace entity @s hotbar.2 with minecraft:rail 2',
 '/item replace entity @s hotbar.3 with minecraft:powered_rail 3',
 '/item replace entity @s hotbar.4 with minecraft:minecart')
$phase=if($Edge){
 $commands[3]=$commands[3].Replace(':stone',':rail')
 'ride-edge'
}else{'ride'}
Invoke-MineComeGameplayScenario -Phase $phase -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages ready,seat,outside -ResumeStages returned -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 if($Blocks.places -ne 7 -or $Blocks.cart_placements -ne 1 -or $Blocks.cart_mounts -ne 2 -or
    $Blocks.cart_rejections -ne 0 -or $Checks.edge -ne [bool]$Edge -or
    $Checks.distance -lt $(if($Edge){5.0099}else{4}) -or !$Checks.shift_exit -or !$Checks.stopped_aboard -or
    $Session.movement.server_cart_ticks -lt 15 -or !$Session.movement.cart_checkpoint -or !$Session.cart_render_frames){
    throw 'Ride, Shift dismount or passenger checkpoint differed.'
 }
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 if($Blocks.places -ne 0 -or $Blocks.cart_placements -ne 0 -or $Blocks.cart_mounts -ne 0 -or
    $Checks.id -cne $First.fixture.checks.id -or !$Checks.grounded -or $Checks.resumed_x -lt .5 -or
    [math]::Abs($Checks.cart_x-($First.fixture.checks.distance-1.5)) -gt .001 -or $Session.movement.server_cart_ticks -ne 0 -or $Session.movement.cart_checkpoint){
    throw 'Passenger or original cart failed to resume at the destination.'
 }
}
