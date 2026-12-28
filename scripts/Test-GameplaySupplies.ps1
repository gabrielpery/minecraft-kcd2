# Command-free Survival supplies, real crafting and a persistent reload.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Survival start failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

function Test-MineComeSupplyChecks($checks){
    foreach($entry in $checks.PSObject.Properties){
        $v=$entry.Value
        if($v.mode -cne 'survival' -or !$v.supplies_intact -or $v.dirt -ne 12 -or $v.saplings -ne 2 -or
           $v.bone_meal -ne 8 -or $v.bread -ne 8 -or $v.torches -ne 4 -or $v.water_buckets -ne 2 -or
           $v.lava_buckets -ne 1 -or $v.seeds -ne 4 -or $v.carrots -ne 2 -or $v.sugar_cane -ne 1){
            throw "Starter inventory changed unexpectedly at $($entry.Name)."
        }
    }
}
function Test-MineComeDepletion($v,$b){
    if($b.mineral_sites -ne 1 -or $b.new_mineral_sites -or $b.mineral_blocks -or
       $v.owned -ne 9 -or $v.target -cne 'minecraft:air' -or $v.stone -ne 3 -or $v.coal_ore -ne 2 -or $v.iron_ore -ne 3 -or
       $v.picks -ne 1 -or $v.pickaxe_damage -ne 1 -or $v.cobblestone -ne 1 -or $v.picked_up -ne 1 -or
       $v.mined_stone -ne 1 -or $v.drops -or $v.logs -ne 1 -or $v.sticks -ne 2 -or $v.planks -ne 3){
        throw 'Mined block, tool wear or recovered cobblestone differs.'
    }
}
Invoke-MineComeGameplayScenario -Phase supplies -JavaHome $JavaHome -ReceiverPath $ReceiverPath -Commands @() `
    -Stages @('placed') -ResumeStages @('reloaded','recipe','equipped','mined') -ReturnStages @('depleted') -Verify {
    param($s,$f,$checks,$b,$folder)
    Test-MineComeSupplyChecks $checks
    $a=$checks.start;$r=$checks.placed
    if(!$s.new_world -or !$s.survival_start -or !$s.starter_supplies -or $a.logs -ne 4 -or $a.owned -ne 9 -or $b.mineral_sites -ne 1 -or
       $b.new_mineral_sites -ne 1 -or $b.mineral_blocks -ne 9 -or $a.target -cne 'minecraft:stone' -or
       $a.free_hotbar -ne 2 -or $r.free_hotbar -ne 2 -or $a.stone -ne 4 -or $a.coal_ore -ne 2 -or $a.iron_ore -ne 3 -or
       $a.crafted_tables -or $a.crafted_planks -or $a.picks -or $a.tables -or $a.block -cne 'minecraft:air' -or
       $r.logs -ne 3 -or $r.owned -ne 10 -or $r.block -cne 'minecraft:crafting_table' -or
       $r.crafted_planks -ne 4 -or $r.crafted_tables -ne 1 -or $r.tables -or $r.planks -or $r.cursor -or
       $f.images[0].world_with_depth_pixels -lt 1){
        throw 'Survival creation, initial inventory, crafting or table placement differs.'
    }
    Write-Output 'SURVIVAL_START_PASS commands=0 logs_left=3 planks_crafted=4 table_placed=1'
} -Reopen {
    param($s,$f,$checks,$b,$folder,$first)
    Test-MineComeSupplyChecks $checks
    $r=$checks.reloaded;$p=$checks.equipped
    if($s.new_world -or $s.survival_start -or $s.starter_supplies -or $r.logs -ne 3 -or $r.owned -ne 10 -or
       $r.free_hotbar -ne 2 -or $r.block -cne 'minecraft:crafting_table' -or $r.crafted_tables -ne 1 -or $r.crafted_planks -ne 4 -or
       $checks.recipe.handler -ne 1 -or $checks.recipe.output -cne 'minecraft:wooden_pickaxe' -or
       $p.slot -ne 7 -or $p.logs -ne 1 -or $p.sticks -ne 2 -or $p.planks -ne 3 -or $p.picks -ne 1 -or
       $p.crafted_planks -ne 12 -or $p.crafted_sticks -ne 4 -or $p.crafted_tables -ne 1 -or
       $p.crafted_pickaxes -ne 1 -or $p.cursor -or $p.inputs -or $p.owned -ne 10 -or $p.handler -ne 0 -or
       $f.images[0].world_with_depth_pixels -lt 1 -or $f.images[2].world_with_depth_pixels -lt 1){
        throw 'Unexpected refill, lost crafting state or incorrect tool after reopening Survival.'
    }
    Test-MineComeDepletion $checks.mined $b
    if($b.survival_breaks -ne 1 -or $f.images[3].world_with_depth_pixels -lt 1){throw 'Missing Survival mining.'}
    Write-Output 'SURVIVAL_REOPEN_PASS refill=0 commands=0 crafted_pickaxe=1 equipped=8 mined=1'
} -ReturnCheck {
    param($s,$f,$checks,$b,$folder,$first)
    Test-MineComeSupplyChecks $checks
    Test-MineComeDepletion $checks.depleted $b
    if($s.new_world -or $s.survival_start -or $s.starter_supplies -or $b.survival_breaks -or
       $f.images[0].world_with_depth_pixels -lt 1){throw 'Unexpected action on return to depleted site.'}
    Write-Output 'SURVIVAL_MINING_PASS regenerated=0 commands=0 wear=1 cobblestone=1'
}
