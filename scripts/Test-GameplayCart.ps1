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
 '/clear @s',
 '/item replace entity @s hotbar.0 with minecraft:rail 6',
 '/item replace entity @s hotbar.1 with minecraft:chest_minecart',
 '/item replace entity @s hotbar.2 with minecraft:hopper_minecart',
 '/item replace entity @s hotbar.3 with minecraft:minecart',
 '/item replace entity @s hotbar.4 with minecraft:diamond 5',
 '/item replace entity @s hotbar.5 with minecraft:iron_ingot 7')
function Assert-MineComeCartInventory($Session,$Fixture,$Checks,$Blocks){
 $image=$Fixture.images[0].metadata
 $carts=@($image.world_cart_details)
 if($Checks.diamonds -ne 5 -or $Checks.iron -ne 7 -or $Blocks.cart_rejections -ne 0 -or
    $Blocks.cart_opens -ne 2 -or !$Session.cart_render_frames -or $image.world_carts -ne 3 -or
    (($carts.id|Sort-Object) -join ',') -cne $Checks.ids -or
    (($carts.type|Sort-Object) -join ',') -cne 'minecraft:chest_minecart,minecraft:hopper_minecart,minecraft:minecart'){
    throw 'Cart count, identity, inventory or rendering differed.'
 }
}
Invoke-MineComeGameplayScenario -Phase cart -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages fleet,chest,hopper -ResumeStages fleet,chest,hopper,removed -ResumeCommands @('/gamemode creative') -Verify {
 param($Session,$Fixture,$Checks,$Blocks,$Folder)
 Assert-MineComeCartInventory $Session $Fixture $Checks $Blocks
 if($Blocks.places -ne 3 -or $Blocks.ground_places -ne 3 -or $Blocks.breaks -ne 0 -or
    $Blocks.cart_placements -ne 3 -or $Blocks.cart_attacks -ne 0){throw 'Cart placement failed.'}
} -Reopen {
 param($Session,$Fixture,$Checks,$Blocks,$Folder,$First)
 Assert-MineComeCartInventory $Session $Fixture $Checks $Blocks
 if($Blocks.places -ne 0 -or $Blocks.breaks -ne 0 -or $Checks.ids -cne $First.fixture.checks.ids -or
    $Blocks.cart_placements -ne 0 -or $Blocks.cart_attacks -ne 1 -or $Checks.remaining -ne 2){
    throw 'Persistence, transfer or empty cart removal differed.'
 }
}
