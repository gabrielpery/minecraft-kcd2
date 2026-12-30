# Standalone Survival test for hotbar selection, hand swaps, Q and Ctrl+Q.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Item keys check failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
$run=[guid]::NewGuid().ToString('N')
$directory=Join-Path $root ('runtime/evidence/gameplay-item-keys-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
[void][IO.Directory]::CreateDirectory($directory)
$patch=Join-Path $directory 'ground-patch.json'
New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
$hash=(Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant()
$phase='drops-keys'
$arguments=@{JavaHome=$JavaHome;InstanceDirectory=(Join-Path $directory 'instance');EvidenceDirectory=(Join-Path $directory $phase);FixturePhase=$phase;WorldBlocks=$true;GroundPatchFile=$patch}
if($ReceiverPath){$arguments.ReceiverPath=$ReceiverPath}
$result=@(& (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments | ForEach-Object {if($_ -isnot [string] -and $_.PSObject.Properties['VerificationFile']){$_}else{Write-Host $_}})
if($result.Count -ne 1){throw "Missing $phase result."}
$v=Get-Content -LiteralPath $result[0].VerificationFile -Raw|ConvertFrom-Json
$file=Join-Path $result[0].EvidenceDirectory 'gameplay-session.json'
$s=Get-Content -LiteralPath $file -Raw|ConvertFrom-Json -Depth 30
$f=$s.fixture;$m=$s.movement;$b=$s.blocks
if($v.result -cne 'passed' -or -not $v.normal_client_exit -or -not $s.new_world -or -not $s.world_blocks_enabled -or
   $f.kind -cne 'minecome_gameplay_drops_fixture_v1' -or $f.mode -cne $phase -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or $f.native_input_verified -or $f.live_kcd_verified -or
   $f.world_id -cne $s.world_id -or $s.kcd_movement_connected -or $f.position_writes_used -or $f.direct_world_inventory_entity_writes){
    throw 'Item keys test did not complete a standalone Minecraft session.'
}
if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or -not $m.terrain_cells_valid -or $m.movement_events -ne 1 -or
   $m.patch_run -cne $run -or $m.patch_sha256 -cne $hash -or (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -cne $hash -or
   $b.failure -or $b.pending -or $b.owned_count -ne 0 -or -not $b.cleanup_complete -or -not $b.controls_released){
    throw 'Ctrl input, ground patch or cleanup differs.'
}
$counts=$s.item_keys
if($counts.swap_requests -ne 2 -or $counts.single_drops -ne 1 -or $counts.stack_drops -ne 1 -or
   $counts.empty -ne 1 -or $counts.blocked -ne 1 -or $counts.corrected_receipts -ne 0 -or
   $b.shield_use.starts -ne 1 -or $b.shield_use.offhand_starts -ne 0 -or $b.shield_use.rejected -ne 0 -or
   !$b.shield_use.controls_released){throw 'Swap gating or shield use on the first resumed press differed.'}
$keys=$f.item_keys
if($f.commands.Count -ne 4 -or -not $f.durability_verified -or -not $f.real_drop_verified -or -not $f.render_pixels_verified -or
   ($keys.name -join ',') -cne 'inventory,swapped,returned,single,stack,settled' -or
   ($keys.slot -join ',') -cne '0,1,1,0,0,1' -or ($keys.stone_count -join ',') -cne '5,5,5,4,0,0' -or
   ($keys.world_stone -join ',') -cne '0,0,0,1,5,5' -or ($keys.wear -join ',') -cne '0,21,17,0,0,17' -or
   ($keys.main -join ',') -cne 'minecraft:stone,minecraft:shield,minecraft:iron_pickaxe,minecraft:stone,minecraft:air,minecraft:iron_pickaxe' -or
   $keys[5].tick -lt ($keys[4].tick+5)){throw 'Item actions or settled inventory differ.'}
foreach($sample in $keys){
    $swapped=$sample.name -ceq 'swapped'
    if($sample.player_id -cne $f.final_state.player_id -or $sample.mode -cne 'survival' -or $sample.pickaxe_count -ne 1 -or
       $sample.pickaxe_damage -ne 17 -or $sample.shields -ne 1 -or $sample.off -cne $(if($swapped){'minecraft:iron_pickaxe'}else{'minecraft:shield'}) -or
       $sample.off_wear -ne $(if($swapped){17}else{21})){throw "Hands or durability differ at $($sample.name)."}
}
$capture=$f.images[0];$meta=$capture.metadata
if($f.images.Count -ne 1 -or $s.dropped_item_render_frames -lt 1 -or $capture.stage -cne 'dropped' -or $capture.file -cne 'drops-dropped.png' -or
   (Get-FileHash -LiteralPath (Join-Path $result[0].EvidenceDirectory $capture.file)).Hash.ToLowerInvariant() -cne $capture.sha256 -or
   $meta.world_id -cne $s.world_id -or $meta.drops_fixture_stage -cne 'dropped' -or $meta.frame_format -ne 2 -or
   $meta.dropped_items.Count -ne 1 -or $meta.dropped_items[0].id -cne $f.drop_id -or
   $meta.dropped_items[0].item -cne 'minecraft:stone' -or $meta.dropped_items[0].count -ne 1 -or
   -not $capture.depth_finite_unit_range -or $capture.world_pixels -lt 100 -or $capture.world_with_depth_pixels -lt ($capture.world_pixels*0.9)){
    throw 'The single thrown stone did not produce the expected item pixels and depth.'
}
[ordered]@{schema=1;kind='minecome_gameplay_item_keys_verification_v1';run=$run;result='passed';actual_minecraft=$true;scripted_guest_input=$true;
    native_input_verified=$false;kcd_connected=$false;session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();item_keys=$keys}|
    ConvertTo-Json -Depth 12|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
Write-Output "GAMEPLAY_ITEM_KEYS_PASS evidence=$directory"
