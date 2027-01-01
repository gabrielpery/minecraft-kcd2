#Requires -Version 5.1
# Explicit reversible tools-only replacement. Never launches/stops games or arms HUD.
[CmdletBinding()]
param([string]$BundleDirectory,[switch]$PreflightOnly,[switch]$Restore,[switch]$Movement,[switch]$Blocks,[switch]$Chat,[switch]$Flight,[switch]$Hands,[switch]$WorldBlocks,
      [switch]$UpgradeAddon,[string]$PreviousBundleDirectory)
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
if($UpgradeAddon){
    if(!$Chat -or !$BundleDirectory -or !$PreviousBundleDirectory -or $Movement -or $Blocks -or $Flight -or $Hands -or $WorldBlocks){throw 'Use -UpgradeAddon with -Chat and both explicit bundle directories only.'}
}elseif($PSBoundParameters.ContainsKey('PreviousBundleDirectory')){throw '-PreviousBundleDirectory requires -UpgradeAddon.'}
if($Flight -or $Hands -or $WorldBlocks){$Chat=$true}
. (Join-Path $PSScriptRoot 'GameplayHudProfile.ps1')
if(-not $BundleDirectory){$BundleDirectory=Join-Path $script:mcGameplayRoot $(if($Chat){'runtime/hud-compositor-gameplay-chat'}elseif($Blocks){'runtime/hud-compositor-gameplay-blocks'}elseif($Movement){'runtime/hud-compositor-gameplay-movement'}else{'runtime/hud-compositor-gameplay'})}
$bundle=Resolve-MineComeGameplayPath $BundleDirectory -InRuntime;$profile=Get-MineComeGameplayProfile -Movement:$Movement -Blocks:$Blocks -Chat:$Chat;$manifest=Assert-MineComeGameplayBundle $bundle $profile
$bin=Get-MineComeGameplayToolsBin $profile;$exe=Join-Path $bin 'KingdomCome.exe'
$previous=Resolve-MineComeGameplayPath (Join-Path $script:mcGameplayRoot $profile.previous_bundle) -InRuntime
$oldManifestPath=Join-Path $previous 'bundle.json';$oldReceiptPath=Join-Path $previous 'installed.json'
if((Get-MineComeGameplayHash $oldManifestPath) -cne $profile.previous_manifest_sha256 -or (Get-MineComeGameplayHash $oldReceiptPath) -cne $profile.previous_receipt_sha256){throw 'Previous owned deployment metadata changed.'}
$old=Read-MineComeGameplayJson $oldManifestPath;$oldReceipt=Read-MineComeGameplayJson $oldReceiptPath
if($old.kind -cne 'minecome_hud_compositor_bundle_v1' -or $oldReceipt.kind -cne 'minecome_hud_install_v1' -or $oldReceipt.target_exe -ine $exe -or $oldReceipt.exe_sha256 -cne $profile.tools_exe_sha256 -or $oldReceipt.bundle -ine $previous){throw 'Previous deployment is not the exact owned tools installation.'}
Assert-MineComeGameplayRecords $old.files;Assert-MineComeGameplayRecords $oldReceipt.files
foreach($record in $old.files){$installed=@($oldReceipt.files|Where-Object{$_.path -ceq $record.path})[0];if($record.sha256 -cne $installed.sha256 -or $record.bytes -ne $installed.bytes){throw 'Previous bundle and installed receipt differ.'}}
$installedPath=Join-Path $bundle 'installed.json';$restorePath=Join-Path $bundle 'restored.json'
$receipt=$null
$addonPath='minecome-hud/addons/MineComeHudCompositor.addon64'
$shaderPath='minecome-hud/shaders/MineComeHud.fx'
$renderPaths=@($addonPath,$shaderPath)
function Assert-ChatUpgradeBackups($Proof,$Original,$Replacement){
    foreach($file in $Original.files){
        if($file.path -cnotin $renderPaths){continue}
        $next=@($Replacement.files|Where-Object{$_.path -ceq $file.path})[0]
        if($file.sha256 -cne $next.sha256){
            Assert-MineComeGameplayFile (Join-Path $Proof ('backup/'+$file.path)) $file
        }
    }
}
function Assert-ChatInstallEvidence($record,$folder){
    $proof=Resolve-MineComeGameplayPath $record.evidence -InRuntime
    if([IO.Path]::GetDirectoryName($proof) -ine (Join-Path $script:mcGameplayRoot 'runtime/evidence') -or
       $record.exe_sha256 -cne $profile.tools_exe_sha256 -or $record.previous_bundle -ine $previous -or
       $record.previous_manifest_sha256 -cne $profile.previous_manifest_sha256 -or $record.previous_receipt_sha256 -cne $profile.previous_receipt_sha256 -or
       (Get-MineComeGameplayHash (Join-Path $proof 'previous-bundle.json')) -cne $profile.previous_manifest_sha256 -or
       (Get-MineComeGameplayHash (Join-Path $proof 'previous-installed.json')) -cne $profile.previous_receipt_sha256 -or
       (Get-MineComeGameplayHash (Join-Path $proof 'gameplay-bundle.json')) -cne (Get-MineComeGameplayHash (Join-Path $folder 'bundle.json'))){
        throw 'Chat installation evidence or baseline ownership differs.'
    }
    foreach($flag in 'armed','game_launched','live_kcd_compositing_verified'){
        if($record.$flag -isnot [bool] -or $record.$flag){throw 'Expected an unarmed chat installation receipt.'}
    }
}
function Assert-ChatStaged($staged){
    foreach($flag in 'preview_armed','game_installation_modified','game_launched','live_kcd_compositing_verified'){
        if($staged.$flag -isnot [bool] -or $staged.$flag){throw 'Expected an unarmed, staged chat bundle.'}
    }
}
# Each frozen version could have been installed directly or upgraded only
# from a version supported by its installer. No repeated or newer pin.
$chatParents=@{
    'pre-pick'=@()
    'pre-focus'=@('pre-pick')
    'pre-recovery'=@('pre-focus','pre-pick')
    'pre-relaunch'=@('pre-recovery','pre-focus','pre-pick')
    'pre-stall'=@('pre-relaunch','pre-recovery','pre-focus','pre-pick')
    'pre-lens'=@('pre-stall','pre-relaunch','pre-recovery','pre-focus','pre-pick')
    'pre-dialogue'=@('pre-lens','pre-stall','pre-relaunch','pre-recovery','pre-focus','pre-pick')
    'pre-portrait'=@('pre-dialogue','pre-lens','pre-stall','pre-relaunch','pre-recovery','pre-focus','pre-pick')
}
function Read-ChatPredecessor([string]$Folder,[string]$ChildPin){
    $path=Resolve-MineComeGameplayPath $Folder -InRuntime
    $pin=Get-MineComeChatPredecessor (Read-MineComeGameplayJson (Join-Path $path 'bundle.json')).profile_sha256
    if($ChildPin -and $pin -cnotin $chatParents[$ChildPin]){throw "Only $($chatParents[$ChildPin] -join ' or ') can supply the inherited chat backup."}
    $selector=@{PrePick=($pin -ceq 'pre-pick');PreFocus=($pin -ceq 'pre-focus');PreRecovery=($pin -ceq 'pre-recovery');PreRelaunch=($pin -ceq 'pre-relaunch');PreStall=($pin -ceq 'pre-stall');PreLens=($pin -ceq 'pre-lens');PreDialogue=($pin -ceq 'pre-dialogue');PrePortrait=($pin -ceq 'pre-portrait')}
    $frozen=Read-MineComeGameplayJson (Get-MineComeGameplayProfilePath -Chat @selector)
    $staged=Assert-MineComeGameplayBundle $path $frozen @selector
    Assert-ChatStaged $staged
    Assert-MineComeGameplayNoArms $path
    if(@($frozen.PSObject.Properties).Count -ne @($profile.PSObject.Properties).Count){throw 'Chat profile fields differ.'}
    foreach($property in $frozen.PSObject.Properties){
        if($property.Name -cne 'files' -and $property.Value -cne $profile.($property.Name)){throw "Only the chat addon and world shader may change: $($property.Name)"}
    }
    foreach($companion in $frozen.files){
        if($companion.path -cin $renderPaths){continue}
        $targetRecord=@($profile.files|Where-Object{$_.path -ceq $companion.path})[0]
        if($companion.sha256 -cne $targetRecord.sha256 -or $companion.bytes -ne $targetRecord.bytes){throw "Chat companion file changed: $($companion.path)"}
    }
    $hash=Get-MineComeGameplayHash (Join-Path $path 'installed.json')
    $record=Read-MineComeGameplayInstallationReceipt $path $frozen $staged $bin
    Assert-ChatInstallEvidence $record $path
    $hasParent=$null -ne $record.PSObject.Properties['addon_previous_bundle']
    if($hasParent -ne ($null -ne $record.PSObject.Properties['addon_previous_receipt_sha256']) -or
       ($hasParent -and (!$chatParents[$pin].Count -or $record.addon_previous_bundle -isnot [string] -or
        !$record.addon_previous_bundle -or $record.addon_previous_receipt_sha256 -isnot [string] -or
        $record.addon_previous_receipt_sha256 -cnotmatch '^[0-9a-f]{64}$'))){throw 'Invalid chat upgrade ancestry.'}
    return [pscustomobject]@{Path=$path;Pin=$pin;Profile=$frozen;Record=$record;Hash=$hash;HasParent=$hasParent}
}
if($UpgradeAddon){
    # Both directions use the exact explicit predecessor. Each upgrade
    # keeps its changed renderer files locally and inherits the six-file backup.
    Assert-ChatStaged $manifest
    Assert-MineComeGameplayNoArms $bundle
    $origin=Read-ChatPredecessor $PreviousBundleDirectory
    $priorBundle=$origin.Path;$prior=$origin.Profile;$priorReceipt=$origin.Record;$priorReceiptHash=$origin.Hash
    $chain=@($origin)
    $baseline=Resolve-MineComeGameplayPath $priorReceipt.backup_directory -InRuntime
    $child=$origin
    while($child.HasParent){
        if($chain.Count -ge $chatParents.Count){throw 'Invalid chat upgrade ancestry.'}
        $ancestor=Read-ChatPredecessor $child.Record.addon_previous_bundle -ChildPin $child.Pin
        if($ancestor.Path -ine $child.Record.addon_previous_bundle -or
           $ancestor.Hash -cne $child.Record.addon_previous_receipt_sha256 -or
           $ancestor.Record.backup_directory -ine $baseline -or
           $chain.Record.evidence -icontains $ancestor.Record.evidence){throw 'Inherited chat upgrade receipt differs.'}
        Assert-ChatUpgradeBackups $child.Record.evidence $ancestor.Profile $child.Profile

        $chain+=$ancestor
        $child=$ancestor
    }
    if($baseline -ine (Join-Path $child.Record.evidence 'backup')){throw 'Unexpected baseline backup directory.'}
    foreach($r in $old.files){Assert-MineComeGameplayFile (Join-Path $baseline $r.path) $r}
    if($Restore){
        $receipt=Read-MineComeGameplayInstallationReceipt $bundle $profile $manifest $bin
        Assert-ChatInstallEvidence $receipt $bundle
        if($receipt.addon_previous_bundle -ine $priorBundle -or $receipt.addon_previous_receipt_sha256 -cne $priorReceiptHash -or
           $receipt.backup_directory -ine $baseline){throw 'Chat upgrade rollback chain differs.'}
        Assert-ChatUpgradeBackups $receipt.evidence $prior $profile

    }elseif((Test-Path -LiteralPath $installedPath) -or (Test-Path -LiteralPath $restorePath)){throw 'Use a fresh gameplay chat upgrade bundle.'}
}
elseif($Restore){$current=Get-MineComeGameplayInstallation -BundleDirectory $bundle -RequireUnarmed -Movement:$Movement -Blocks:$Blocks -Chat:$Chat;$receipt=$current.InstalledReceipt}
elseif(Test-Path -LiteralPath $installedPath){$null=Get-MineComeGameplayInstallation -BundleDirectory $bundle -RequireUnarmed -Movement:$Movement -Blocks:$Blocks -Chat:$Chat;Write-Output "GAMEPLAY_HUD_ALREADY_INSTALLED verified=true bundle=$bundle no_changes=true";return}
Assert-MineComeGameplayNoArms $bin
if(Test-Path -LiteralPath (Join-Path $bin 'dxgi.dll.minecome-disabled')){throw 'Conflicting disabled proxy preserved; expected the exact active owned installation.'}
$entries=@()
foreach($next in $profile.files){
    $before=@($old.files|Where-Object{$_.path -ceq $next.path})[0]
    $target=Resolve-MineComeGameplayPath (Join-Path $bin $next.path)
    if($UpgradeAddon){
        $before=@($prior.files|Where-Object{$_.path -ceq $next.path})[0]
        if($next.path -ceq $addonPath -and $before.sha256 -ceq $next.sha256){throw 'Chat addon upgrade requires a different addon.'}
        if($Restore){$source=Join-Path $priorBundle $next.path;$expected=$next;$replacement=$before}
        else{$source=Join-Path $bundle $next.path;$expected=$before;$replacement=$next}
    }
    elseif($Restore){$backupRoot=Resolve-MineComeGameplayPath $receipt.backup_directory -InRuntime;$source=Resolve-MineComeGameplayPath (Join-Path $backupRoot $next.path) -InRuntime;$expected=$next;$replacement=$before}
    else{$source=Join-Path $bundle $next.path;$expected=$before;$replacement=$next}
    Assert-MineComeGameplayFile $target $expected;Assert-MineComeGameplayFile $source $replacement
    $entries+=[pscustomobject]@{Relative=$next.path;Target=$target;Source=$source;Old=$expected;New=$replacement;Backup=$null;Temp=$null;Swapped=$false}
}
$gameOpen=@(Get-Process KingdomCome -ErrorAction SilentlyContinue).Count -ne 0
if($UpgradeAddon -and $gameOpen){throw 'Close KCD2 before checking or changing the gameplay addon.'}
if($PreflightOnly){[ordered]@{kind='minecome_gameplay_hud_preflight_v1';restore=[bool]$Restore;target_exe=$exe;bundle=$bundle;verified_current_files=6;verified_replacement_files=6;game_open=$gameOpen;requires_game_closed=$true;armed=$false;files_changed=$false}|ConvertTo-Json;Write-Output 'GAMEPLAY_HUD_PREFLIGHT_PASS no_changes=true';return}
function Assert-GameplayMutationReady([switch]$Reverting){
    if(@(Get-Process KingdomCome -ErrorAction SilentlyContinue).Count){throw 'Close KCD2 normally before changing renderer files; no process will be stopped.'}
    if((Get-MineComeGameplayHash $exe) -cne $profile.tools_exe_sha256){throw 'Tools executable changed.'}
    if($UpgradeAddon -and !$Reverting){
        Assert-MineComeGameplayNoArms $bundle
        foreach($link in $chain){
            Assert-MineComeGameplayNoArms $link.Path
            if((Get-MineComeGameplayHash (Join-Path $link.Path 'installed.json')) -cne $link.Hash -or
               (Test-Path -LiteralPath (Join-Path $link.Path 'restored.json'))){throw 'Chat predecessor changed during upgrade.'}
        }
        foreach($companion in $entries){
            $pin=if($companion.Swapped){$companion.New}else{$companion.Old}
            Assert-MineComeGameplayFile $companion.Target $pin
        }
    }
    $addonEntry=@($entries|Where-Object{$_.Relative -ceq $addonPath})[0]
    if($addonEntry.Temp -and (Test-Path -LiteralPath $addonEntry.Temp)){
        if($addonEntry.Temp -cne ($addonEntry.Target+'.minecome-gameplay-'+$run+'.tmp')){throw 'Unexpected transaction temporary-file path.'}
        Assert-MineComeGameplayNoArms $bin $addonEntry.Temp $addonEntry.New
    }else{Assert-MineComeGameplayNoArms $bin}
}
Assert-GameplayMutationReady
$run=[guid]::NewGuid().ToString('N');$evidence=Resolve-MineComeGameplayPath (Join-Path $script:mcGameplayRoot ('runtime/evidence/gameplay-hud-'+$(if($Restore){'restore-'}else{'install-'})+[DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss')+'-'+$run)) -InRuntime
$backup=Join-Path $evidence 'backup';[IO.Directory]::CreateDirectory($backup)|Out-Null
# Only files in the transaction get backups, temporary files or replacements.
$changes=@($entries|Where-Object{!$UpgradeAddon -or ($_.Relative -cin $renderPaths -and $_.Old.sha256 -cne $_.New.sha256)})
foreach($entry in $changes){$entry.Backup=Join-Path $backup $entry.Relative;[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($entry.Backup))|Out-Null;Assert-MineComeGameplayFile $entry.Target $entry.Old;[IO.File]::Copy($entry.Target,$entry.Backup,$false);Assert-MineComeGameplayFile $entry.Backup $entry.Old}
[IO.File]::Copy($oldManifestPath,(Join-Path $evidence 'previous-bundle.json'),$false)
[IO.File]::Copy($oldReceiptPath,(Join-Path $evidence 'previous-installed.json'),$false)
[IO.File]::Copy((Join-Path $bundle 'bundle.json'),(Join-Path $evidence 'gameplay-bundle.json'),$false)
Write-MineComeGameplayJson (Join-Path $evidence 'prepared.json') ([ordered]@{schema=1;kind='minecome_gameplay_hud_transaction_v1';run=$run;restore=[bool]$Restore;target_exe=$exe;backup_directory=$backup;old_files=@($entries|ForEach-Object{$_.Old});new_files=@($entries|ForEach-Object{$_.New});game_launched=$false;armed=$false})
$attempted=[Collections.Generic.List[object]]::new();$rollback=@()
try{
    foreach($entry in $changes){
        Assert-GameplayMutationReady;Assert-MineComeGameplayFile $entry.Target $entry.Old;Assert-MineComeGameplayFile $entry.Source $entry.New
        $entry.Temp=Resolve-MineComeGameplayPath ($entry.Target+'.minecome-gameplay-'+$run+'.tmp')
        [IO.File]::Copy($entry.Source,$entry.Temp,$false);Assert-MineComeGameplayFile $entry.Temp $entry.New
        Assert-GameplayMutationReady;Assert-MineComeGameplayFile $entry.Target $entry.Old
        $attempted.Add($entry);[IO.File]::Replace($entry.Temp,$entry.Target,[NullString]::Value);$entry.Swapped=$true;Assert-MineComeGameplayFile $entry.Target $entry.New
    }
    Assert-GameplayMutationReady;foreach($entry in $entries){Assert-MineComeGameplayFile $entry.Target $entry.New}
    if($Restore){
        $destination=$restorePath
        $result=[ordered]@{schema=1;kind='minecome_gameplay_hud_restore_v1';utc=[DateTime]::UtcNow.ToString('o');installation_receipt=$installedPath;target_exe=$exe;evidence=$evidence;files=$old.files;armed=$false;game_launched=$false}
        if($UpgradeAddon){$result.files=$prior.files}
    }else{
        $destination=$installedPath
        $result=[ordered]@{schema=1;kind='minecome_gameplay_hud_install_v1';status='installed_unarmed';utc=[DateTime]::UtcNow.ToString('o');profile_sha256=$manifest.profile_sha256;target_exe=$exe;exe_sha256=$profile.tools_exe_sha256;bundle=$bundle;files=$profile.files;previous_manifest_sha256=$profile.previous_manifest_sha256;previous_receipt_sha256=$profile.previous_receipt_sha256;previous_bundle=$previous;backup_directory=$backup;evidence=$evidence;armed=$false;game_launched=$false;live_kcd_compositing_verified=$false}
        if($UpgradeAddon){
            # Normal -Restore must still find all six baseline files. The renderer backup stays in this transaction's evidence.
            $result.backup_directory=$baseline
            $result.addon_previous_bundle=$priorBundle
            $result.addon_previous_receipt_sha256=$priorReceiptHash
        }
    }
    if($UpgradeAddon){
        $pending=Join-Path $evidence 'pending-receipt.json'
        Write-MineComeGameplayJson $pending $result
        [IO.File]::Move($pending,(Resolve-MineComeGameplayPath $destination -InRuntime))
    }else{Write-MineComeGameplayJson $destination $result}
}catch{
    $failure=$_.Exception.Message
    for($i=$attempted.Count-1;$i-ge 0;$i--){$entry=$attempted[$i];try{
        Assert-GameplayMutationReady -Reverting
        if((Get-MineComeGameplayHash $entry.Target) -ceq $entry.Old.sha256){continue}
        Assert-MineComeGameplayFile $entry.Target $entry.New;Assert-MineComeGameplayFile $entry.Backup $entry.Old
        $temporary=Resolve-MineComeGameplayPath ($entry.Target+'.minecome-rollback-'+$run+'.tmp');[IO.File]::Copy($entry.Backup,$temporary,$false);[IO.File]::Replace($temporary,$entry.Target,[NullString]::Value);Assert-MineComeGameplayFile $entry.Target $entry.Old
        $rollback+=[ordered]@{path=$entry.Relative;restored=$true}
    }catch{$rollback+=[ordered]@{path=$entry.Relative;restored=$false;error=$_.Exception.Message}}}
    Write-MineComeGameplayJson (Join-Path $evidence 'failed.json') ([ordered]@{failure=$failure;rollback=$rollback;backups=$backup;game_launched=$false;armed=$false})
    throw "Gameplay HUD change failed; verified backups retained at $backup. $failure"
}finally{
    foreach($entry in $entries){if($entry.Temp -and (Test-Path -LiteralPath $entry.Temp) -and (Get-MineComeGameplayHash $entry.Temp) -ceq $entry.New.sha256){[IO.File]::Delete($entry.Temp)}}
}
Write-Output "GAMEPLAY_HUD_CHANGE_COMPLETE restore=$([bool]$Restore) bundle=$bundle evidence=$evidence armed=false game_launched=false"
