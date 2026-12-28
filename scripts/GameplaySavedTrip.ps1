#Requires -Version 7.3
# ScriptedWorld can reopen only a verified disposable copy, never the source
# instance. Keep all game IO on the ordinary launcher and Minecraft paths.
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
# Keep the Explore backup bound in sync with GameplayBlocks.EXPLORE_BLOCK_LIMIT.
$script:mcGameplayTripBlockLimit=4096
function Assert-GameplayTripBlocks($Actual,$Expected){
    if($Actual -isnot [array] -or $Expected -isnot [array] -or $Actual.Count -ne $Expected.Count -or $Expected.Count -gt $script:mcGameplayTripBlockLimit){
        throw 'Saved trip block count differs.'
    }
    $cells=@{}
    foreach($b in $Expected){
        $key="$($b.x),$($b.y),$($b.z)"
        if(!$b.state -or $cells.ContainsKey($key)){throw 'Duplicate or invalid trip block.'}
        $cells[$key]=$b.state
    }
    foreach($b in $Actual){
        $key="$($b.x),$($b.y),$($b.z)"
        if(!$cells.ContainsKey($key) -or $cells[$key] -cne $b.state){throw 'Trip block position or state differs.'}
        $cells.Remove($key)
    }
}
function Test-GameplayBackupPath([string]$Path){
    $parent=Split-Path -Parent $Path
    return ((Split-Path -Leaf $Path) -ceq 'play-copy' -and
        (Split-Path -Parent $parent) -ieq (Join-Path $script:mcGameplayRoot 'runtime/evidence') -and
        (Split-Path -Leaf $parent) -cmatch '^[a-zA-Z0-9_-]+$')
}
function Open-GameplayTripLock([string]$World){
    # Existing Minecraft locks are advisory evidence only once the handle is
    # closed. Hold our read-only, exclusive handle until publication. A backup
    # may omit the lock entirely. Never create a file in the source.
    $path=Resolve-MineComeGameplayPath (Join-Path $World 'session.lock') -InRuntime
    if(!(Test-Path -LiteralPath $path)){return}
    try{return [IO.File]::Open($path,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::None)}
    catch{throw 'Saved trip session.lock is in use or inaccessible.'}
}
function Assert-GameplayTripUnlinked([string]$ExistingPath){
    # The roots have already been confined to runtime. Recheck the full path
    # for every opened file without invoking a PowerShell provider per parent.
    for($node=$ExistingPath;$node;$node=[IO.Path]::GetDirectoryName($node)){
        if([IO.File]::GetAttributes($node) -band [IO.FileAttributes]::ReparsePoint){
            throw 'Saved trip contains a redirected entry.'
        }
    }
}
function Get-GameplayTripInventory([string]$World){
    $World=Resolve-MineComeGameplayPath $World -InRuntime
    $entries=[Collections.Generic.Dictionary[string,string]]::new([StringComparer]::Ordinal)
    $directories=[Collections.Generic.Stack[string]]::new()
    $directories.Push($World)
    $hasLock=$false
    while($directories.Count){
        $folder=$directories.Pop()
        Assert-GameplayTripUnlinked $folder
        foreach($entry in ([IO.DirectoryInfo]::new($folder)).EnumerateFileSystemInfos()){
            if($entry.Attributes -band [IO.FileAttributes]::ReparsePoint){throw 'Saved trip contains a redirected entry.'}
            $name=[IO.Path]::GetRelativePath($World,$entry.FullName)
            if($name -ieq 'session.lock'){
                if($entry -isnot [IO.FileInfo]){throw 'Invalid saved trip lock.'}
                $hasLock=$true
            }elseif($entry -is [IO.DirectoryInfo]){
                $entries.Add($name,'directory')
                $directories.Push($entry.FullName)
            }else{
                Assert-GameplayTripUnlinked $entry.FullName
                $stream=[IO.File]::Open($entry.FullName,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
                try{$entries.Add($name,[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream)))}
                finally{$stream.Dispose()}
            }
        }
    }
    [pscustomobject]@{Entries=$entries;HasLock=$hasLock}
}
function Assert-GameplayTripInventory($Expected,$Actual,[switch]$Staged){
    if($Actual.HasLock -ne (!$Staged -and $Expected.HasLock) -or $Actual.Entries.Count -ne $Expected.Entries.Count){
        throw 'Saved trip tree changed during copy.'
    }
    foreach($entry in $Expected.Entries.GetEnumerator()){
        if(!$Actual.Entries.ContainsKey($entry.Key) -or $Actual.Entries[$entry.Key] -cne $entry.Value){
            throw 'Saved trip file changed during copy.'
        }
    }
}
function Get-GameplayTripProof([string]$SourceEvidence,[string]$BackupDirectory){
    $evidence=Resolve-MineComeGameplayPath $SourceEvidence -InRuntime
    $evidenceRoot=Join-Path $script:mcGameplayRoot 'runtime/evidence'
    if((Split-Path -Parent $evidence) -ine $evidenceRoot -or
       (Split-Path -Leaf $evidence) -cnotmatch '^gameplay-kcd-[0-9]{8}-[0-9]{6}-([0-9a-f]{32})$'){
        throw 'Expected one completed KCD session in runtime/evidence.'
    }
    $sourceRun=$Matches[1]
    $v=Read-MineComeGameplayJson (Join-Path $evidence 'verification.json')
    $s=Read-MineComeGameplayJson (Join-Path $evidence 'gameplay-session.json')
    if($v.kind -cne 'minecome_gameplay_kcd_session_v1' -or $s.kind -cne 'minecome_gameplay_session_v1' -or
       $v.run -cne $sourceRun -or $s.run -cne $sourceRun -or !$v.explore_profile -or !$v.world_blocks_profile -or
       !$v.normal_client_exit -or !$s.normal_shutdown_requested -or !$s.producer_finished -or
       $s.failure -or $s.producer_failure -or !$s.controls_released -or $s.standalone -or
       $s.save -cne 'MineCome-Gameplay' -or !$s.world_id -or $s.world_id -cne $s.movement.world_id -or
       !$s.movement.resume_checkpoint_present -or !$s.movement.cleanup_complete -or $s.movement.failure -or
       $s.movement.terrain_failure -or !$s.blocks.cleanup_complete -or $s.blocks.failure){
        throw 'Saved trip requires a clean guest shutdown and complete save receipts.'
    }
    $pos=$s.movement.resume_checkpoint
    $glide=$pos.gliding
    if($glide -isnot [bool] -or $pos.flying -or $pos.falling){throw 'Unsupported saved trip posture.'}
    $backup=[bool]$BackupDirectory
    if($backup){
        # A failed host can still have a clean guest shutdown. Only a separate,
        # pre-existing Play backup can exercise recovery. Never open the live save.
        $world=Resolve-MineComeGameplayPath $BackupDirectory -InRuntime
        if(!(Test-GameplayBackupPath $world) -or $v.instance -ine (Join-Path $script:mcGameplayRoot 'runtime/gameplay/play/instance') -or
           !$s.persistent_world -or !$s.input_connected -or !$s.input_cleanup_complete -or
           $v.result -cnotin @('failed','passed') -or !(Test-Path -LiteralPath (Join-Path $world 'level.dat') -PathType Leaf)){
            throw 'Expected an existing isolated Play backup and matching launcher receipts.'
        }
    }else{
        if($v.result -cne 'passed' -or !$v.scripted_world -or !$s.scripted_world -or !$s.new_world -or
           $s.input_armed_seen -or $s.input_connected -or $s.input_events_applied -or
           $s.fixture.result -cne 'passed' -or $v.elytra_check -ne $glide){
            throw 'Saved trip requires a successful isolated scripted source with no input.'
        }
        if($glide){
            if(!$s.fixture.rocket_boost_verified -or $s.blocks.owned_count -ne 0){throw 'Expected a boosted glide on an empty route.'}
            $prefix='flight-check'
            $null=& (Join-Path $PSScriptRoot 'Test-KcdElytra.ps1') -VerifyEvidenceDirectory $evidence
        }else{
            if($v.travel_metres -lt 72 -or !$s.fixture.landing_verified){throw 'Expected a landed travel check.'}
            $prefix='travel'
            $null=& (Join-Path $PSScriptRoot 'Test-KcdExploration.ps1') -VerifyEvidenceDirectory $evidence
        }
        $instance=Resolve-MineComeGameplayPath $v.instance -InRuntime
        if((Split-Path -Parent $instance) -ine (Join-Path $script:mcGameplayRoot 'runtime/gameplay') -or
           (Split-Path -Leaf $instance) -cnotmatch ('^'+$prefix+'-[a-f0-9]{32}$')){
            throw 'Only disposable travel or glide sources are accepted.'
        }
        $world=Resolve-MineComeGameplayPath (Join-Path $instance 'saves/MineCome-Gameplay') -InRuntime
    }
    $lock=Open-GameplayTripLock $world
    try{
        $inventory=Get-GameplayTripInventory $world
        if($inventory.HasLock -ne ($null -ne $lock)){throw 'Saved trip lock changed during validation.'}
        $marker=Read-MineComeGameplayJson (Join-Path $world 'minecome-world.json')
        $binding=Read-MineComeGameplayJson (Join-Path $world 'minecome-terrain/binding.json')
        $coverage=Read-MineComeGameplayJson (Join-Path $world 'minecome-terrain/coverage.json')
        $ledger=Read-MineComeGameplayJson (Join-Path $world 'minecome-blocks.json')
    }finally{if($null -ne $lock){$lock.Dispose()}}
    # Old saved trips predate block_limit and could hold at most 256 cells.
    # Only a receipt from the larger Explore profile can attest to more.
    $limit=if($s.blocks.PSObject.Properties['block_limit']){$s.blocks.block_limit}else{256}
    if($marker.world_id -cne $s.world_id -or $binding.world_id -cne $s.world_id -or
       $coverage.world_id -cne $s.world_id -or $ledger.world_id -cne $s.world_id -or
       $binding.patch_sha256 -cne $s.movement.patch_sha256 -or $coverage.digest -cne $s.movement.terrain_digest -or
       $coverage.generation -ne $s.movement.terrain_generation -or $ledger.revision -ne $s.blocks.revision -or
       $ledger.blocks.Count -ne $s.blocks.owned_count -or ($limit -isnot [int] -and $limit -isnot [long]) -or
       $limit -notin @(64,256,$script:mcGameplayTripBlockLimit) -or $ledger.blocks.Count -gt $limit -or
       (!$backup -and ($ledger.blocks.Count -gt 1 -or
         ($ledger.blocks.Count -and $ledger.blocks[0].state -cne 'minecraft:redstone_lamp[lit=false]'))) -or
       $binding.resume.x -ne $pos.x -or $binding.resume.y -ne $pos.y -or $binding.resume.z -ne $pos.z){
        throw 'Saved trip identity, checkpoint or coverage changed.'
    }
    Assert-GameplayTripBlocks $ledger.blocks $s.blocks.blocks
    $lamp=$null
    if(!$backup -and $ledger.blocks.Count){
        $lamp=$ledger.blocks[0]
        if("$($lamp.x), $($lamp.y), $($lamp.z)" -cne $s.fixture.circuit.lamp){throw 'Circuit lamp position differs.'}
    }
    $storedGlide=$binding.resume.PSObject.Properties['gliding']
    if(($null -ne $storedGlide -and $storedGlide.Value -eq $true) -ne $glide){throw 'Checkpoint glide state changed.'}
    [pscustomobject]@{Source=$world;Inventory=$inventory;Run=$sourceRun;Backup=$backup;BlockRecords=$ledger.blocks;WorldId=$s.world_id;Resume=$pos;Lamp=$lamp;Tiles=$s.movement.terrain_tiles
        Digest=$coverage.digest;Blocks=$ledger.blocks.Count;Glide=$glide;Patch=$binding.patch_sha256}
}

function Copy-GameplayTripTree([string]$From,[string]$To,[switch]$Root,$Inventory,[string]$RequestDirectory,$Request){
    $ErrorActionPreference='Stop'
    $separator=[IO.Path]::DirectorySeparatorChar
    $comparison=[StringComparison]::OrdinalIgnoreCase
    $play=Join-Path $script:mcGameplayRoot 'runtime/gameplay/play'
    foreach($path in @($From,$To,$RequestDirectory)){
        if(!$path){continue}
        $absolute=[IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetFullPath($path))+$separator
        if($absolute.StartsWith($play+$separator,$comparison) -or ($play+$separator).StartsWith($absolute,$comparison)){
            throw 'The live Play directory is not a saved trip fixture.'
        }
    }
    $From=[IO.Path]::TrimEndingDirectorySeparator((Resolve-MineComeGameplayPath $From -InRuntime))
    $To=[IO.Path]::TrimEndingDirectorySeparator((Resolve-MineComeGameplayPath $To -InRuntime))
    if(!$Root -or !(Test-Path -LiteralPath $From -PathType Container) -or
       ($To+$separator).StartsWith($From+$separator,$comparison)){throw 'Require an independent saved trip directory.'}
    if(Test-Path -LiteralPath $To){throw 'Never merge or overwrite trip folders.'}
    if($RequestDirectory){
        $requestFile=Resolve-MineComeGameplayPath (Join-Path $RequestDirectory 'saved-trip.json') -InRuntime
        if(!$Request -or !$Inventory -or $requestFile.StartsWith($From+$separator,$comparison) -or (Test-Path -LiteralPath $requestFile)){
            throw 'Require an isolated source and a fresh request file.'
        }
    }
    $parent=Split-Path -Parent $To
    $name='.saved-trip-stage-'+[guid]::NewGuid().ToString('N')
    $stage=Join-Path $parent $name
    $owned=$false;$requestPublished=$false
    $lock=Open-GameplayTripLock $From
    try{
        if(!$Inventory){$Inventory=Get-GameplayTripInventory $From}
        if($Inventory.HasLock -ne ($null -ne $lock)){throw 'Saved trip lock changed during copy.'}
        [void][IO.Directory]::CreateDirectory($parent)
        $null=Resolve-MineComeGameplayPath $stage -InRuntime
        [void](New-Item -ItemType Directory -Path $parent -Name $name -ErrorAction Stop)
        $owned=$true
        $copyRoot=if($RequestDirectory){Join-Path $stage 'saves/MineCome-Gameplay'}else{$stage}
        [void][IO.Directory]::CreateDirectory($copyRoot)
        foreach($entry in $Inventory.Entries.GetEnumerator()){
            $source=[IO.Path]::GetFullPath($entry.Key,$From)
            $copy=[IO.Path]::GetFullPath($entry.Key,$copyRoot)
            if(!$source.StartsWith($From+$separator,$comparison) -or !$copy.StartsWith($copyRoot+$separator,$comparison)){
                throw 'Saved trip file outside its tree.'
            }
            Assert-GameplayTripUnlinked $source
            Assert-GameplayTripUnlinked ([IO.Path]::GetDirectoryName($copy))
            if($entry.Value -ceq 'directory'){
                [void][IO.Directory]::CreateDirectory($copy)
                Assert-GameplayTripUnlinked $copy
                continue
            }
            # Deny concurrent writers while reading. Create independent writable
            # files even when the original backup itself has read-only attributes.
            $reader=[IO.File]::Open($source,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)
            try{
                $writer=[IO.File]::Open($copy,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
                try{$reader.CopyTo($writer)}finally{$writer.Dispose()}
            }finally{$reader.Dispose()}
        }
        if($RequestDirectory){
            $temporary=Join-Path $stage 'saved-trip.json'
            Write-MineComeGameplayJson $temporary $Request -Compact
            if((Get-Item -LiteralPath $temporary).Length -gt 1MB){throw 'Saved trip request exceeds the guest read bound.'}
            $requestHash=Get-MineComeGameplayHash $temporary
        }
        # Compare whole trees, including empty directories. A source file can
        # change after its individual copy, or a new file can appear meanwhile.
        Assert-GameplayTripInventory $Inventory (Get-GameplayTripInventory $copyRoot) -Staged
        Assert-GameplayTripInventory $Inventory (Get-GameplayTripInventory $From)
        $null=Resolve-MineComeGameplayPath $stage -InRuntime
        $null=Resolve-MineComeGameplayPath $To -InRuntime
        if($RequestDirectory){
            $null=Resolve-MineComeGameplayPath $requestFile -InRuntime
            if((Get-MineComeGameplayHash $temporary) -cne $requestHash){throw 'Staged trip request changed.'}
            [IO.File]::Move($temporary,$requestFile,$false)
            $requestPublished=$true
        }
        # Same-parent rename publishes the complete instance without merging.
        [IO.Directory]::Move($stage,$To)
        $owned=$false
    }finally{
        if($null -ne $lock){$lock.Dispose()}
        if($owned){
            $checked=Resolve-MineComeGameplayPath $stage -InRuntime
            if((Split-Path -Parent $checked) -ine $parent -or (Split-Path -Leaf $checked) -cne $name){
                throw 'Refusing cleanup outside the saved trip staging directory.'
            }
            try{
                if($requestPublished -and (Get-MineComeGameplayHash $requestFile) -ceq $requestHash){
                    [IO.File]::Delete($requestFile)
                }
            }finally{[IO.Directory]::Delete($checked,$true)}
        }
    }
}
function New-GameplaySavedTrip($Proof,[string]$Instance,[string]$Evidence,[string]$Run){
    $destination=Resolve-MineComeGameplayPath $Instance -InRuntime
    $out=Resolve-MineComeGameplayPath $Evidence -InRuntime
    if($Run -cnotmatch '^[a-f0-9]{32}$' -or $destination -ine (Join-Path $script:mcGameplayRoot ('runtime/gameplay/saved-trip-'+$Run)) -or
       (Split-Path -Parent $out) -ine (Join-Path $script:mcGameplayRoot 'runtime/evidence') -or
       (Split-Path -Leaf $out) -cnotmatch ('^gameplay-kcd-[0-9]{8}-[0-9]{6}-'+$Run+'$') -or (Test-Path -LiteralPath $destination)){
        throw 'Restore destination must be a fresh directory owned by this check.'
    }
    $source=Resolve-MineComeGameplayPath $Proof.Source -InRuntime
    $instanceRoot=Split-Path -Parent (Split-Path -Parent $source)
    $backup=$Proof.PSObject.Properties['Backup'] -and $Proof.Backup -eq $true
    if(($backup -and !(Test-GameplayBackupPath $source)) -or
       (!$backup -and ((Split-Path -Parent $instanceRoot) -ine (Join-Path $script:mcGameplayRoot 'runtime/gameplay') -or
       (Split-Path -Leaf $instanceRoot) -cnotmatch '^(travel|flight-check)-[0-9a-f]{32}$' -or
       $source -ine (Join-Path $instanceRoot 'saves/MineCome-Gameplay'))) -or
       $Proof.Run -cnotmatch '^[0-9a-f]{32}$' -or $Proof.Run -ceq $Run -or
       !(Test-Path -LiteralPath $out -PathType Container) -or (Test-Path -LiteralPath (Join-Path $out 'saved-trip.json'))){
        throw 'Require an isolated source and a fresh request file.'
    }
    $request=[ordered]@{schema=1;kind='minecome_saved_trip_request_v1';run=$Run;source_run=$Proof.Run;world_id=$Proof.WorldId
        checkpoint=$Proof.Resume;tiles=$Proof.Tiles;terrain_digest=$Proof.Digest;blocks=$Proof.Blocks;lamp=$Proof.Lamp;patch_sha256=$Proof.Patch}
    if($backup){$request.backup=$true;$request.block_records=$Proof.BlockRecords}
    Copy-GameplayTripTree $source $destination -Root -Inventory $Proof.Inventory -RequestDirectory $out -Request $request
}
