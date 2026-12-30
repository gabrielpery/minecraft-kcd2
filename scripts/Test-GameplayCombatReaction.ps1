# Offline proof checks. Never invoke a game setter or access a real save.
[CmdletBinding()]param()
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){$code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters;if($code -ne 0){throw "Reaction test failed: $code"};return}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayCombatReaction.ps1')
$id='0123456789abcdef0123456789abcdef'
$fixture=[pscustomobject]@{world_id='world';target_token=1;native_health_before=100;native_health_after=65
 reaction_window=@{kind='minecome_native_combat_reaction_window_v1';weapon='diamond_sword';world_id='world';actor_token=1;before=100;after=65;elapsed_ms=1200}}
function Get-BoneSamples{
 for($i=-10;$i -le 20;$i++){
  [pscustomobject]@{schema=1;run=$id;time=(1+.05*$i);hp=$(if($i -lt 0){100}else{65})
   head=@((.002*($i%2)),0,1.72);chest=@(0,0,1.46)}
 }
}
$rows=@(Get-BoneSamples)
if((Measure-GameplayHitReaction $rows $id $fixture).native_motion_observed){throw 'Counted idle motion.'}
$rows[12].head[0]=.13
if((Measure-GameplayHitReaction $rows $id $fixture).native_motion_observed){throw 'Counted a single-frame outlier.'}
$rows[13].head[0]=.14
$m=Measure-GameplayHitReaction $rows $id $fixture
if(!$m.native_motion_observed -or $m.head.onset_ms -ne 100 -or $m.head.peak_ms -ne 150 -or $m.chest.response_samples){throw 'Missed a head recoil.'}
$rows[0].head[0]=.1
if((Measure-GameplayHitReaction $rows $id $fixture).native_motion_observed){throw 'Ignored similarly large idle motion.'}
$rows[17].chest[1]=.11;$rows[18].chest[1]=.13
if(!(Measure-GameplayHitReaction $rows $id $fixture).native_motion_observed){throw 'Missed a chest recoil.'}
$bad=@({$rows[2].run='other'},{$rows[4].time=$rows[3].time},{$rows[15].hp=90},{$rows[15].hp=100},{$rows[20].head[2]=[double]::NaN},{$rows[20].chest=@(0,1)},{$rows[23].hp=0})
foreach($edit in $bad){
 $rows=@(Get-BoneSamples)
 & $edit
 $rejected=$false
 try{$null=Measure-GameplayHitReaction $rows $id $fixture}catch{$rejected=$true}
 if(!$rejected){throw "Accepted malformed NPC sample ($edit)"}
}
$proof=[pscustomobject]@{combat=[pscustomobject]@{hit_indicator_bursts=1;hit_indicator_count=3};hit_particle_frames=1}
Assert-GameplayHitIndicators $proof @(7,1)
Assert-GameplayHitIndicators $proof @(7,2)
$proof.combat.hit_indicator_bursts=2;$proof.combat.hit_indicator_count=6
Assert-GameplayHitIndicators $proof @(7,6.25)
$proof.combat.hit_indicator_count=12
Assert-GameplayHitIndicators $proof @(12,12)
foreach($badProof in @(@(1,12,1),@(2,11,1),@(2,12,0),@(3,12,1))){
 $proof.combat.hit_indicator_bursts=$badProof[0];$proof.combat.hit_indicator_count=$badProof[1];$proof.hit_particle_frames=$badProof[2]
 $failed=$false
 try{Assert-GameplayHitIndicators $proof @(12,12)}catch{$failed=$true}
 if(!$failed){throw 'Accepted a wrong hit count or missing HUD evidence.'}
}
'GameplayCombatReaction passed 20 offline checks.'
