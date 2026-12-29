# Two Survival sessions. Every edit goes through the vanilla sign screen.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Sign check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/gamemode survival',
 '/item replace entity @s hotbar.0 with minecraft:oak_sign',
 '/item replace entity @s hotbar.1 with minecraft:stone 2',
 '/item replace entity @s hotbar.2 with minecraft:spruce_sign',
 '/item replace entity @s hotbar.3 with minecraft:glow_ink_sac',
 '/item replace entity @s hotbar.4 with minecraft:diamond_pickaxe',
 '/item replace entity @s hotbar.5 with minecraft:yellow_dye',
 '/item replace entity @s hotbar.6 with minecraft:honeycomb')
$oak='minecraft:oak_sign[rotation=4,waterlogged=false]'
$wall='minecraft:spruce_wall_sign[facing=west,waterlogged=false]'
$original='East gate|meadow|bridge|'
$revised="The $original"
function Assert-SignLayout($B,[bool]$Detached){
 $actual=@($B.blocks|ForEach-Object{"$($_.x),$($_.y),$($_.z)=$($_.state)"})
 $expected=@("2,64,0=$oak",'2,64,-2=minecraft:stone')
 if(!$Detached){$expected+=@('2,65,-2=minecraft:stone',"1,65,-2=$wall")}
 if($B.owned_count -ne $expected.Count -or ($actual|Sort-Object) -join ';' -cne (($expected|Sort-Object) -join ';')){
  throw 'Saved signs or supporting stones changed.'
 }
}
Invoke-MineComeGameplayScenario -Phase sign -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands $commands `
 -Stages typing,oak,edited,glowing,dyed,wall -ResumeStages reloaded,detached -Verify {
 param($s,$f,$checks,$b,$folder)
 Assert-SignLayout $b $false
 if($b.places -ne 4 -or $b.ground_places -ne 2 -or $b.breaks -or
    $checks.oak.edits -ne 1 -or $checks.oak.oak -cne $oak -or $checks.oak.post -cne $original -or
    $checks.edited.edits -ne 2 -or $checks.edited.post -cne $revised -or $checks.edited.glowing -or
    !$checks.glowing.glowing -or $checks.glowing.ink -or $checks.glowing.post -cne $revised -or
    $checks.wall.edits -ne 3 -or $checks.wall.wall -cne $wall -or $checks.wall.board -cne 'Market|west road||' -or
    $checks.dyed.color -cne 'yellow' -or !$checks.waxed.waxed -or !$checks.locked.waxed -or
    $checks.locked.edits -ne 2 -or $b.sign_uses -ne 5 -or $f.images[0].metadata.screen_kind -cne 'SignEditScreen' -or
    ($f.images[1..4].world_sha256|Sort-Object -Unique).Count -ne 4){
  throw 'Expected two distinct saved oak texts, visible glow ink and one spruce wall message.'
 }
 foreach($frame in $f.images[1..5]){
  if($frame.metadata.screen_kind -cne 'none'){throw 'The sign editor was not closed before the world capture.'}
 }
} -Reopen {
 param($s,$f,$checks,$b,$folder,$first)
 Assert-SignLayout $b $true
 foreach($key in 'oak','post','glowing','color','waxed','wall','board','owned','ink','signs','drops'){
  if($checks.reloaded.$key -cne $first.fixture.checks.wall.$key){throw "Saved sign changed at $key."}
 }
 $end=$checks.detached
 if($b.breaks -ne 1 -or $b.survival_breaks -ne 1 -or $b.places -or $end.edits -or $end.mined -ne 1 -or
    $end.drops+$end.signs -ne 1 -or $end.post -cne $revised -or !$end.glowing -or
    $end.wall -cne 'minecraft:air' -or $end.board -or $end.owned -ne 2 -or
    $f.images[0].world_sha256 -ceq $f.images[1].world_sha256){
  throw 'Mining the backing should detach one spruce sign and leave the glowing oak text intact.'
 }
}
