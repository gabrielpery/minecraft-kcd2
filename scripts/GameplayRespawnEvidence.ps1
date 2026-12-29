# At death the exact stack must exist. After respawn a vanilla pickup can
# remove it. Older captures have no pickup statistic and must keep the drop.
function Assert-MineComeRespawnDiamonds {
    param([Parameter(Mandatory)]$State,[Parameter(Mandatory)][guid]$DropId,[switch]$AtDeath)
    $drops=@($State.drops)
    $hasStat=$null -ne $State.PSObject.Properties['diamond_pickups']
    if($DropId -eq [guid]::Empty){throw 'Missing death-drop identity.'}
    if(!$AtDeath -and $State.alive -and $drops.Count -eq 0 -and $State.diamond_count -eq 3 -and
       $hasStat -and $State.diamond_pickups -eq 3){return}
    if($drops.Count -ne 1 -or $drops[0].id -cne $DropId.ToString('D') -or $drops[0].item -cne 'minecraft:diamond' -or
       $drops[0].count -ne 3 -or $State.diamond_count -ne 0 -or ($hasStat -and $State.diamond_pickups -ne 0)){
        throw 'Expected one original three-diamond drop or its verified vanilla pickup.'
    }
}
