# Exercise both shield hands using synthetic KCD2 attacks and real vanilla damage.
[CmdletBinding(DefaultParameterSetName='Run')]
param([Parameter(ParameterSetName='Run')][string]$JavaHome='C:/Program Files/Java/jdk-24',
      [Parameter(ParameterSetName='Verify',Mandatory)][string]$VerifyEvidenceDirectory)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Shield check failed with exit code $code"};return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
function Read-ShieldData([string]$Path){Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json -Depth 40}
if($VerifyEvidenceDirectory){
 $directory=(Resolve-Path -LiteralPath $VerifyEvidenceDirectory).Path
}else{
 . (Join-Path $PSScriptRoot 'HudGroundMovement.ps1')
 $run=[guid]::NewGuid().ToString('N')
 $directory=Join-Path $root ('runtime/evidence/gameplay-shield-'+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)
 [void][IO.Directory]::CreateDirectory($directory)
 $patch=Join-Path $directory 'ground-patch.json'
 New-HudGroundMovementPatch $run -WideWalking|ConvertTo-Json -Depth 12 -Compress|Set-Content -LiteralPath $patch -Encoding utf8NoBOM
 $arguments=@{JavaHome=$JavaHome;InstanceDirectory=(Join-Path $directory 'instance');EvidenceDirectory=(Join-Path $directory 'combat-shield')
    FixturePhase='combat-shield';WorldBlocks=$true;Combat=$true;GroundPatchFile=$patch}
 & (Join-Path $PSScriptRoot 'Start-GameplayGuest.ps1') @arguments |ForEach-Object {if($_ -is [string]){Write-Host $_}}
}
$patch=Join-Path $directory 'ground-patch.json'
$terrain=Read-ShieldData $patch
$d=Join-Path $directory 'combat-shield'
$v=Read-ShieldData (Join-Path $d 'verification.json')
$file=Join-Path $d 'gameplay-session.json'
$s=Read-ShieldData $file
$f=$s.fixture;$b=$s.blocks;$c=$s.combat;$m=$s.movement;$h=$b.shield_use
if($s.kind -cne 'minecome_gameplay_session_v1' -or $s.failure -or -not $s.world_blocks_enabled -or
   $v.kind -cne 'minecome_gameplay_guest_session_v1' -or $v.fixture -cne 'combat-shield' -or $v.run -cne $s.run -or
   $v.result -cne 'passed' -or -not $v.normal_client_exit -or $v.kcd_connected -or -not $s.new_world -or
   $s.kcd_movement_connected -or $s.host_command_typing_verified -or $s.stop_reason -cne 'combat_fixture_complete' -or
   -not $s.normal_shutdown_requested -or -not $s.controls_released -or -not $s.producer_finished -or $s.producer_failure -or
   $f.kind -cne 'minecome_gameplay_combat_fixture_v1' -or $f.mode -cne 'combat-shield' -or $f.result -cne 'passed' -or $f.failure -or
   -not $f.actual_minecraft -or -not $f.standalone_scripted -or -not $f.synthetic_host -or $f.native_input_verified -or
   $f.live_kcd_verified -or $f.position_writes_used -or $f.direct_health_inventory_entity_writes -or $f.world_id -cne $s.world_id){
 throw 'Shield world, scripted scope or guest exit differs.'
}
if($m.failure -or -not $m.cleanup_complete -or -not $m.controls_released -or $m.patch_run -cne $terrain.run -or
   $m.patch_sha256 -cne (Get-FileHash -LiteralPath $patch).Hash.ToLowerInvariant() -or
   $b.failure -or $b.pending -or -not $b.cleanup_complete -or -not $b.controls_released -or $b.owned_count -ne 0 -or
   ($c.PSObject.Properties['failure'] -and $c.failure) -or -not $c.cleanup_complete -or $c.pending -or
   $c.outgoing_hits -ne 0 -or $c.attacks_dispatched -ne 0 -or $c.hit_ack -ne 0 -or $c.hurt_ack -ne 6 -or
   $c.incoming_hurts -ne 6 -or $c.incoming_receipts.Count -ne 6 -or $c.incoming_pending -ne 0 -or
   $c.incoming_arrow_adapters_created -ne 3 -or $c.incoming_arrow_adapters_removed -ne 3 -or $c.incoming_arrow_adapters_active -ne 0){
 throw 'Shield combat queue, terrain or ownership differs.'
}
if(-not $h.controls_released -or $h.starts -ne 3 -or $h.offhand_starts -ne 2 -or $h.preserved_ticks -lt 20 -or
   $h.rejected -ne 0 -or -not $f.inventory_lowered_shield -or -not $f.attack_suppressed -or -not $f.shield_broke -or
   $f.shield_hits.Count -ne 6 -or $f.final_state.using -or $f.final_state.blocking -or $f.final_state.health -ne 4 -or
   $f.final_state.offhand -cne 'minecraft:air' -or $f.final_state.held -cne 'minecraft:diamond_sword'){
 throw 'Shield hold, release, inventory, attack suppression or breakage differs.'
}
$health=@(20,20,20,20,12,12,4)
for($i=0;$i -lt 6;$i++){
 $hit=$c.incoming_receipts[$i];$state=$f.shield_hits[$i]
 $arrow=$i -in 1,2,4;$blocked=$i -in 0,1,2,4
 $type=if($arrow){'minecraft:arrow'}else{'minecraft:mob_attack'}
 $kind=if($arrow){'projectile'}else{'melee'}
 $result=if($blocked){'blocked'}else{'damaged'}
 if($hit.seq -ne ($i+1) -or $hit.attacker_token -ne 1 -or $hit.requested_damage -ne 8 -or $hit.result -cne $result -or
    $hit.blocked_damage -ne (8*[int]$blocked) -or $hit.health_before -ne $health[$i] -or $hit.health_after -ne $health[$i+1] -or
    $hit.life -ne 0 -or $hit.kind -cne $kind -or $hit.damage_type -cne $type -or $hit.projectile_tag -ne $arrow -or
    $hit.source_utc_ms -le 0 -or $hit.applied_utc_ms -lt ($hit.source_utc_ms-50) -or $state.seq -ne ($i+1) -or
    $state.mode -cne 'survival' -or $state.armor -ne 0 -or $state.health -ne $health[$i+1] -or
    $state.facing_attacker -ne ($i -ne 3) -or $state.blocking -ne ($i -lt 4) -or $state.using -ne ($i -lt 4) -or
    $state.held_damage -ne @(9,18,0,0,0,0)[$i] -or $state.offhand_damage -ne @(0,0,9,9,0,0)[$i]){
  throw "Vanilla shield or damage evidence differs at hit $($i+1)."
 }
}
if(($f.images.stage -join '|') -cne 'shield-main|shield-off'){throw 'Both shield captures are required.'}
foreach($image in $f.images){
 $meta=$image.metadata
 if($image.file -cne ('combat-'+$image.stage+'.png') -or $meta.combat_fixture_stage -cne $image.stage -or
    $meta.world_id -cne $s.world_id -or $meta.frame_format -ne 2 -or $meta.screen_kind -cne 'none' -or
    -not $meta.hand_pass_rendered -or $image.hud_pixels -lt 1000 -or
    (Get-FileHash -LiteralPath (Join-Path $d $image.file)).Hash.ToLowerInvariant() -cne $image.sha256){
  throw 'Shield hand capture metadata, pixels or image content changed.'
 }
}
[ordered]@{schema=1;kind='minecome_shield_verification_v1';result='passed';run=$s.run;world_id=$s.world_id
 actual_minecraft=$true;scripted_guest_input=$true;synthetic_host=$true;native_input_verified=$false
 session_sha256=(Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant();receipts=$c.incoming_receipts}|
 ConvertTo-Json -Depth 12|Set-Content -LiteralPath (Join-Path $directory 'verification.json') -Encoding utf8NoBOM
Write-Output "GAMEPLAY_SHIELD_PASS evidence=$directory"
