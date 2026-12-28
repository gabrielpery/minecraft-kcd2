#Requires -Version 7.3
# Isolated metadata and copy boundaries only. Neither game is launched.
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $root 'scripts/GameplaySavedTrip.ps1')
$script:checks=0
function Assert-Trip([bool]$Value,[string]$Reason){$script:checks++;if(!$Value){throw $Reason}}
function Assert-TripRefused([scriptblock]$Action,[string]$Reason){
    $msg=$null
    try{& $Action | Out-Null}catch{$msg=$_.Exception.Message}
    Assert-Trip ($msg -like $Reason) "Expected '$Reason', received '$msg'"
}
$id=[guid]::NewGuid().ToString('N')
$fixtureParent=Resolve-MineComeGameplayPath (Join-Path $root 'runtime/evidence') -InRuntime
[void][IO.Directory]::CreateDirectory($fixtureParent)
$fixtureName="fixture-trip-$id"
$fixtureRoot=Join-Path $fixtureParent $fixtureName
[void](New-Item -Path $fixtureParent -Name $fixtureName -ItemType Directory -ErrorAction Stop)
try{
# Use a private project layout even for tests of the launcher's exact paths.
$root=$fixtureRoot
$script:mcGameplayRoot=$fixtureRoot
$dir=Join-Path $root "runtime/evidence/fixture-trip-$id"
$source=Join-Path $dir 'source'
$target=Join-Path $dir 'copy'
[void][IO.Directory]::CreateDirectory((Join-Path $source 'district/empty'))
Set-Content -LiteralPath (Join-Path $source 'session.lock') -Value 'active'
Set-Content -LiteralPath (Join-Path $source 'district/session.lock') -Value 'ordinary'
Set-Content -LiteralPath (Join-Path $source 'level.dat') -Value 'source bytes'
Set-Content -LiteralPath (Join-Path $source 'district/save.dat') -Value 'data'
$level=Join-Path $source 'level.dat'
$hash=Get-MineComeGameplayHash $level
Copy-GameplayTripTree $source $target -Root
Assert-Trip (!(Test-Path -LiteralPath (Join-Path $target 'session.lock'))) 'Copied root lock'
Assert-Trip (Test-Path -LiteralPath (Join-Path $target 'district/session.lock')) 'Ignored a nested file'
Assert-Trip (Test-Path -LiteralPath (Join-Path $target 'district/empty') -PathType Container) 'Dropped an empty folder'
Assert-Trip ((Get-MineComeGameplayHash (Join-Path $target 'level.dat')) -ceq $hash) 'Copy differs'
Set-Content -LiteralPath (Join-Path $target 'level.dat') -Value 'changed copy'
Assert-Trip ((Get-MineComeGameplayHash $level) -ceq $hash) 'Editing copy mutated the source'
Assert-TripRefused {Copy-GameplayTripTree $source $target -Root} 'Never merge*'
Assert-TripRefused {Copy-GameplayTripTree $source (Join-Path $source 'copy') -Root} 'Require an independent*'
Assert-TripRefused {Copy-GameplayTripTree $source (Join-Path $root "reject-$id") -Root} 'Gameplay staging*'
Assert-TripRefused {Copy-GameplayTripTree $source (Join-Path $dir 'no-root')} 'Require an independent*'
$play=Join-Path $root 'runtime/gameplay/play/instance/saves/MineCome-Gameplay'
Assert-TripRefused {Copy-GameplayTripTree $play (Join-Path $dir 'no-play') -Root} 'The live Play directory*'
Assert-TripRefused {Copy-GameplayTripTree (Join-Path $root 'runtime/gameplay') (Join-Path $dir 'no-parent') -Root} 'The live Play directory*'
Assert-TripRefused {Copy-GameplayTripTree $source $play -Root} 'The live Play directory*'
$held=[IO.File]::Open((Join-Path $source 'session.lock'),[IO.FileMode]::Open,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
try{
    Assert-TripRefused {Copy-GameplayTripTree $source (Join-Path $dir 'locked') -Root} 'Saved trip session.lock is in use*'
    Assert-Trip (!(Test-Path -LiteralPath (Join-Path $dir 'locked'))) 'A locked save left a target'
}finally{$held.Dispose()}
Assert-TripRefused {Get-GameplayTripProof $dir} 'Expected one completed*'
$snapshot=Join-Path $dir 'play-copy'
Assert-Trip (Test-GameplayBackupPath $snapshot) 'A separate evidence copy was refused'
Assert-Trip (!(Test-GameplayBackupPath (Join-Path $root 'runtime/gameplay/play/instance/saves/MineCome-Gameplay'))) 'Offered the normal save to the diagnostic'
Assert-Trip (!(Test-GameplayBackupPath (Join-Path $root 'runtime/gameplay/play-copy'))) 'Accepted a source in the launcher instance tree'
$one=[pscustomobject]@{x=1;y=64;z=-3;state='minecraft:spruce_log[axis=y]'}
$two=[pscustomobject]@{x=1;y=65;z=-3;state='minecraft:spruce_log[axis=y]'}
$other=[pscustomobject]@{x=1;y=64;z=-3;state='minecraft:spruce_log[axis=x]'}
Assert-GameplayTripBlocks @($one,$two) @($two,$one)
Assert-TripRefused {Assert-GameplayTripBlocks @($one) @($other)} 'Trip block position or state differs.'
Assert-TripRefused {Assert-GameplayTripBlocks @($one) @($two)} 'Trip block position or state differs.'
Assert-TripRefused {Assert-GameplayTripBlocks @($one,$two) @($two,$two)} 'Duplicate or invalid trip block.'
Assert-TripRefused {Assert-GameplayTripBlocks @($one,$one) @($one,$two)} 'Trip block position or state differs.'
Assert-TripRefused {Assert-GameplayTripBlocks @($one,$two) @($two)} 'Saved trip block count differs.'
$fullBuild=@(0..255 | ForEach-Object {[pscustomobject]@{x=$_;y=64;z=0;state='minecraft:redstone_block'}})
Assert-GameplayTripBlocks $fullBuild $fullBuild[255..0]
# Long, canonical connected states exercise the byte bound as well as the count.
$wall='minecraft:mossy_cobblestone_wall[east=none,north=none,south=none,up=true,waterlogged=false,west=none]'
$exploreBuild=@(0..4095 | ForEach-Object {[pscustomobject]@{x=($_%64)-32;y=64;z=($_ -shr 6)-32;state=$wall}})
Assert-GameplayTripBlocks $exploreBuild $exploreBuild[4095..0]
$overBuild=$exploreBuild+@($two)
Assert-TripRefused {Assert-GameplayTripBlocks $overBuild $overBuild} 'Saved trip block count differs.'
$instance=Join-Path $root "runtime/gameplay/saved-trip-$id"
$receipt=Join-Path $root "runtime/evidence/gameplay-kcd-20260101-000000-$id"
$proof=[pscustomobject]@{Source=$source;Run=('f'*32)}
Assert-TripRefused {New-GameplaySavedTrip $proof $target $receipt $id} 'Restore destination*'
Assert-TripRefused {New-GameplaySavedTrip $proof $instance $dir $id} 'Restore destination*'
Assert-TripRefused {New-GameplaySavedTrip $proof $instance $receipt $id} 'Require an isolated source*'
Assert-Trip (!(Test-Path -LiteralPath $instance)) 'Failed validation left an instance'
if($IsWindows){
    $link=Join-Path $source 'redirect'
    try{
        [void](New-Item -ItemType Junction -Path $link -Target $target)
        Assert-TripRefused {Copy-GameplayTripTree $source (Join-Path $dir 'reject') -Root} 'Saved trip contains a redirected entry*'
        Assert-Trip (!(Test-Path -LiteralPath (Join-Path $dir 'reject'))) 'A nested redirect left a partial copy'
        Assert-TripRefused {Copy-GameplayTripTree $link (Join-Path $dir 'reject2') -Root} 'Linked gameplay path refused*'
        Assert-TripRefused {Copy-GameplayTripTree $source (Join-Path $link 'nested') -Root} 'Linked gameplay path refused*'
    }finally{
        if((Test-Path -LiteralPath $link) -and ((Get-Item -LiteralPath $link).LinkType -eq 'Junction')){
            [IO.Directory]::Delete($link,$false)
        }
    }
}
# Exercise the normal Play-backup proof and publication with synthetic data.
Copy-GameplayTripTree $source $snapshot -Root
$sourceRun=[guid]::NewGuid().ToString('N')
$original=Join-Path $root "runtime/evidence/gameplay-kcd-20260101-000000-$sourceRun"
[void][IO.Directory]::CreateDirectory($original)
[void][IO.Directory]::CreateDirectory((Join-Path $snapshot 'minecome-terrain'))
$worldId=[guid]::NewGuid().ToString()
$checkpoint=@{x=1;y=64;z=-3;gliding=$false;flying=$false;falling=$false}
$movement=@{world_id=$worldId;resume_checkpoint_present=$true;cleanup_complete=$true;failure=$null;terrain_failure=$null
    resume_checkpoint=$checkpoint;patch_sha256=('a'*64);terrain_digest=('b'*64);terrain_generation=1;terrain_tiles=1}
$blocks=@{cleanup_complete=$true;failure=$null;revision=1;owned_count=1;blocks=@($one)}
Write-MineComeGameplayJson (Join-Path $original 'verification.json') @{
    kind='minecome_gameplay_kcd_session_v1';run=$sourceRun;explore_profile=$true;world_blocks_profile=$true
    normal_client_exit=$true;instance=(Join-Path $root 'runtime/gameplay/play/instance');result='passed'}
Write-MineComeGameplayJson (Join-Path $original 'gameplay-session.json') @{
    kind='minecome_gameplay_session_v1';run=$sourceRun;world_id=$worldId;save='MineCome-Gameplay';movement=$movement;blocks=$blocks
    normal_shutdown_requested=$true;producer_finished=$true;failure=$null;producer_failure=$null;controls_released=$true
    standalone=$false;persistent_world=$true;input_connected=$true;input_cleanup_complete=$true}
Write-MineComeGameplayJson (Join-Path $snapshot 'minecome-world.json') @{world_id=$worldId}
Write-MineComeGameplayJson (Join-Path $snapshot 'minecome-terrain/binding.json') @{world_id=$worldId;patch_sha256=$movement.patch_sha256;resume=$checkpoint}
Write-MineComeGameplayJson (Join-Path $snapshot 'minecome-terrain/coverage.json') @{world_id=$worldId;digest=$movement.terrain_digest;generation=1}
Write-MineComeGameplayJson (Join-Path $snapshot 'minecome-blocks.json') @{world_id=$worldId;revision=1;blocks=@($one)}
Assert-TripRefused {Get-GameplayTripProof $original $play} 'Expected an existing isolated Play backup*'
$proof=Get-GameplayTripProof $original $snapshot
$backupLevel=Join-Path $snapshot 'level.dat'
$backupLock=Join-Path $snapshot 'session.lock'
$initialBytes=[IO.File]::ReadAllBytes($backupLevel)
[void][IO.Directory]::CreateDirectory($receipt)
Set-Content -LiteralPath $backupLevel -Value 'changed before copy'
Assert-TripRefused {New-GameplaySavedTrip $proof $instance $receipt $id} 'Saved trip file changed*'
[IO.File]::WriteAllBytes($backupLevel,$initialBytes)
Assert-Trip (!(Test-Path -LiteralPath $instance)) 'Stale preflight created an instance'

# Inject late changes after the last copy using a locally scoped wrapper.
# No timing sleeps or production-only test switches are required.
$writeRequest=(Get-Command Write-MineComeGameplayJson).ScriptBlock
$faults=@('rewrite','new-folder','new-lock','damage-copy','request-error','large-request','request-race','instance-race')
if($IsWindows){$faults+='redirect-copy'}
foreach($fault in $faults){
    $caseRun=[guid]::NewGuid().ToString('N')
    $caseEvidence=Join-Path $root "runtime/evidence/gameplay-kcd-20260101-000000-$caseRun"
    [void][IO.Directory]::CreateDirectory($caseEvidence)
    $caseRequest=Join-Path $caseEvidence 'saved-trip.json'
    $caseInstance=Join-Path $root "runtime/gameplay/saved-trip-$caseRun"
    $lateFolder=Join-Path $snapshot 'new-folder'
    $sentinel=Join-Path $caseInstance 'not-ours.txt'
    $reason=switch($fault){
        'rewrite' {'Saved trip file changed*'}
        'new-folder' {'Saved trip tree changed*'}
        'new-lock' {'Saved trip tree changed*'}
        'damage-copy' {'Saved trip file changed*'}
        'redirect-copy' {'Saved trip contains a redirected entry*'}
        'request-error' {'Staged request interrupted'}
        'large-request' {'Saved trip request exceeds*'}
        default {'*Move*'}
    }
    & {
        function Write-MineComeGameplayJson($Path,$Value,[switch]$Compact){
            & $writeRequest $Path $Value -Compact:$Compact
            switch($fault){
                'rewrite' {Set-Content -LiteralPath $backupLevel -Value 'newer source'}
                'new-folder' {[void][IO.Directory]::CreateDirectory($lateFolder)}
                'new-lock' {Set-Content -LiteralPath $backupLock -Value 'new session'}
                'damage-copy' {Set-Content -LiteralPath (Join-Path (Split-Path -Parent $Path) 'saves/MineCome-Gameplay/level.dat') -Value 'damaged'}
                'redirect-copy' {
                    $lateLink=Join-Path (Split-Path -Parent $Path) 'saves/MineCome-Gameplay/redirect'
                    [void](New-Item -ItemType Junction -Path $lateLink -Target $snapshot)
                }
                'request-error' {throw 'Staged request interrupted'}
                'large-request' {[IO.File]::AppendAllText($Path,(' '*1MB))}
                'request-race' {[IO.File]::WriteAllText($caseRequest,'another request')}
                'instance-race' {[void][IO.Directory]::CreateDirectory($caseInstance);[IO.File]::WriteAllText($sentinel,'another copy')}
            }
        }
        Assert-TripRefused {New-GameplaySavedTrip $proof $caseInstance $caseEvidence $caseRun} $reason
    }
    if($fault -eq 'rewrite'){
        Assert-Trip ((Get-Content -LiteralPath $backupLevel) -ceq 'newer source') 'Rolled back a change to the source'
        [IO.File]::WriteAllBytes($backupLevel,$initialBytes)
    }
    if($fault -eq 'new-folder'){[IO.Directory]::Delete($lateFolder,$false)}
    if($fault -eq 'new-lock'){[IO.File]::Delete($backupLock)}
    if($fault -eq 'redirect-copy'){Assert-Trip ((Get-MineComeGameplayHash $backupLevel) -ceq $hash) 'Cleanup followed a staged junction'}
    if($fault -eq 'request-race'){Assert-Trip ([IO.File]::ReadAllText($caseRequest) -ceq 'another request') 'Overwrote a competing request'}
    else{Assert-Trip (!(Test-Path -LiteralPath $caseRequest)) "Published request after $fault"}
    if($fault -eq 'instance-race'){Assert-Trip ([IO.File]::ReadAllText($sentinel) -ceq 'another copy') 'Overwrote a competing instance'}
    else{Assert-Trip (!(Test-Path -LiteralPath $caseInstance)) "Published instance after $fault"}
    Assert-Trip (@(Get-ChildItem -LiteralPath (Join-Path $root 'runtime/gameplay') -Force -Filter '.saved-trip-stage-*').Count -eq 0) "Stage survived $fault"
}
New-GameplaySavedTrip $proof $instance $receipt $id
$published=Read-MineComeGameplayJson (Join-Path $receipt 'saved-trip.json')
Assert-Trip ($published.run -ceq $id -and $published.source_run -ceq $sourceRun -and $published.backup) 'Request identity changed'
Assert-Trip (!$published.PSObject.Properties['Inventory']) 'Internal file inventory leaked into the request'
Assert-GameplayTripInventory $proof.Inventory (Get-GameplayTripInventory (Join-Path $instance 'saves/MineCome-Gameplay')) -Staged
Assert-Trip (!(Test-Path -LiteralPath $backupLock) -and (Get-MineComeGameplayHash $backupLevel) -ceq $hash) 'Changed the original backup'

# A stale lock file must be excluded and held read-only through staging.
Set-Content -LiteralPath $backupLock -Value 'closed world'
$lockHash=Get-MineComeGameplayHash $backupLock
$lockedProof=Get-GameplayTripProof $original $snapshot
$lockRun=[guid]::NewGuid().ToString('N')
$lockedInstance=Join-Path $root "runtime/gameplay/saved-trip-$lockRun"
$lockEvidence=Join-Path $root "runtime/evidence/gameplay-kcd-20260101-000000-$lockRun"
[void][IO.Directory]::CreateDirectory($lockEvidence)
$sourceAttributes=[IO.File]::GetAttributes($backupLevel)
try{
    [IO.File]::SetAttributes($backupLevel,($sourceAttributes -bor [IO.FileAttributes]::ReadOnly))
    & {
        function Write-MineComeGameplayJson($Path,$Value,[switch]$Compact){
            $busy=$false
            try{
                $otherHandle=[IO.File]::Open($backupLock,[IO.FileMode]::Open,[IO.FileAccess]::ReadWrite,[IO.FileShare]::ReadWrite)
                $otherHandle.Dispose()
            }catch [IO.IOException]{$busy=$true}
            Assert-Trip $busy 'Released the session lock while the source was still in use'
            & $writeRequest $Path $Value -Compact:$Compact
        }
        New-GameplaySavedTrip $lockedProof $lockedInstance $lockEvidence $lockRun
    }
    $publishedWorld=Join-Path $lockedInstance 'saves/MineCome-Gameplay'
    Assert-Trip (!(Test-Path -LiteralPath (Join-Path $publishedWorld 'session.lock'))) 'Published an old world lock'
    Assert-Trip ((Get-MineComeGameplayHash $backupLock) -ceq $lockHash) 'Source lock was changed or retained'
    Assert-Trip (([IO.File]::GetAttributes($backupLevel) -band [IO.FileAttributes]::ReadOnly) -ne 0) 'Modified source file protections'
    Set-Content -LiteralPath (Join-Path $publishedWorld 'level.dat') -Value 'copy only'
    Assert-Trip ((Get-MineComeGameplayHash $backupLevel) -ceq $hash) 'Writing the disposable instance affected the read-only backup'
}finally{[IO.File]::SetAttributes($backupLevel,$sourceAttributes)}

# Prove a full Explore archive through the same validation, publication and
# verification paths. The source and the receipt are both private fixtures.
$sessionPath=Join-Path $original 'gameplay-session.json'
$ledgerPath=Join-Path $snapshot 'minecome-blocks.json'
$session=Read-MineComeGameplayJson $sessionPath
$session.blocks.blocks=$exploreBuild
$session.blocks.owned_count=$exploreBuild.Count
$ledger=@{world_id=$worldId;revision=1;blocks=$exploreBuild}
$ledgerJson=$ledger|ConvertTo-Json -Depth 12 -Compress
[IO.File]::WriteAllText($ledgerPath,$ledgerJson)
[IO.File]::WriteAllText($sessionPath,($session|ConvertTo-Json -Depth 12 -Compress))
Assert-TripRefused {Get-GameplayTripProof $original $snapshot} 'Saved trip identity*'
$session.blocks|Add-Member -NotePropertyName block_limit -NotePropertyValue 256
[IO.File]::WriteAllText($sessionPath,($session|ConvertTo-Json -Depth 12 -Compress))
Assert-TripRefused {Get-GameplayTripProof $original $snapshot} 'Saved trip identity*'
$session.blocks.block_limit='4096'
[IO.File]::WriteAllText($sessionPath,($session|ConvertTo-Json -Depth 12 -Compress))
Assert-TripRefused {Get-GameplayTripProof $original $snapshot} 'Saved trip identity*'
$session.blocks.block_limit=4096
[IO.File]::WriteAllText($sessionPath,($session|ConvertTo-Json -Depth 12 -Compress))
$exploreProof=Get-GameplayTripProof $original $snapshot
$exploreRun=[guid]::NewGuid().ToString('N')
$exploreInstance=Join-Path $root "runtime/gameplay/saved-trip-$exploreRun"
$exploreEvidence=Join-Path $root "runtime/evidence/gameplay-kcd-20260101-000000-$exploreRun"
[void][IO.Directory]::CreateDirectory($exploreEvidence)
New-GameplaySavedTrip $exploreProof $exploreInstance $exploreEvidence $exploreRun
$requestPath=Join-Path $exploreEvidence 'saved-trip.json'
$large=Read-MineComeGameplayJson $requestPath
Assert-Trip ($large.backup -and $large.blocks -eq 4096 -and $large.block_records.Count -eq 4096) 'Full Explore request was truncated'
Assert-Trip ((Get-Item -LiteralPath $requestPath).Length -le 1MB -and [IO.File]::ReadAllLines($requestPath).Count -eq 1) 'Expected compact bounded request'
Assert-GameplayTripBlocks $large.block_records $exploreBuild
Assert-GameplayTripInventory $exploreProof.Inventory (Get-GameplayTripInventory (Join-Path $exploreInstance 'saves/MineCome-Gameplay')) -Staged
$ledger.blocks[-1].state='minecraft:stone'
[IO.File]::WriteAllText($ledgerPath,($ledger|ConvertTo-Json -Depth 12 -Compress))
Assert-TripRefused {Get-GameplayTripProof $original $snapshot} 'Trip block position or state differs.'
[IO.File]::WriteAllText($ledgerPath,$ledgerJson.PadRight(1MB+1))
Assert-TripRefused {Get-GameplayTripProof $original $snapshot} 'Oversized gameplay metadata*'
}finally{
    $script:mcGameplayRoot=Split-Path -Parent $PSScriptRoot
    $checkedFixture=Resolve-MineComeGameplayPath $fixtureRoot -InRuntime
    if((Split-Path -Parent $checkedFixture) -ine $fixtureParent -or (Split-Path -Leaf $checkedFixture) -cne $fixtureName){
        throw 'Refusing fixture cleanup outside its temporary directory.'
    }
    [IO.Directory]::Delete($checkedFixture,$true)
}
Write-Output "GAMEPLAY_SAVED_TRIP_POLICY_PASS checks=$script:checks"
