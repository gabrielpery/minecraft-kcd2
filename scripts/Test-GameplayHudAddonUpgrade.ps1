#Requires -Version 7.3
# Synthetic tools tree and profiles only. No environment inventory or real renderer files.
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
$fixture=Join-Path ([IO.Path]::GetTempPath()) ('minecome-addon-'+[guid]::NewGuid().ToString('N'))
$fixtureBin=Join-Path $fixture 'bin';$base=Join-Path $fixture 'runtime/base'
$from=Join-Path $fixture 'runtime/hud-before';$to=Join-Path $fixture 'runtime/hud-after'
$installer=Join-Path $fixture 'scripts/Install-GameplayHud.ps1'
$config=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5.json'
$frozen=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-pick.json'
$addon='minecome-hud/addons/MineComeHudCompositor.addon64'
$shader='minecome-hud/shaders/MineComeHud.fx'
$options=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$from;BundleDirectory=$to}
function PutFile($path,[string]$content){
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path))
    [IO.File]::WriteAllText($path,$content)
}
function PutJson($path,$obj){PutFile $path ($obj|ConvertTo-Json -Depth 10)}
function Digest($path){(Get-FileHash -LiteralPath $path).Hash.ToLowerInvariant()}
function Require($ok,$message){if(!$ok){throw $message}}
function Refuse([scriptblock]$action,$reason){
    try{& $action|Out-Null}catch{if($_.Exception.Message -notlike "*$reason*"){throw};return}
    throw "Expected refusal for $reason"
}
function MakeRecords($folder,$profile,$version){
    foreach($pin in $profile.files){
        $path=Join-Path $folder $pin.path
        $content=if($version -eq 'base' -or $pin.path -ceq $addon){$version}elseif($version -cin 'lens','dialogue' -and $pin.path -ceq $shader){"paired-lens"}elseif($version -eq 'portrait' -and $pin.path -ceq $shader){"paired-portrait"}else{$pin.path}
        PutFile $path $content
        $pin.bytes=$content.Length;$pin.sha256=Digest $path
    }
}
function MakeBundle($folder,$profile,$version){
    MakeRecords $folder $profile $version
    PutFile (Join-Path $folder 'proxy-build-receipt.json') 'proxy'
    $profile.build_receipt_sha256=Digest (Join-Path $folder 'proxy-build-receipt.json')
    PutJson $config $profile
    PutJson (Join-Path $folder 'bundle.json') @{
        schema=3;kind='minecome_gameplay_hud_bundle_v3';stream_protocol=3;ui_input_protocol=6;gameplay_keyboard_api=5
        tools_only=$true;arm_config_relative_path=$profile.arm_config_relative_path;profile_sha256=(Digest $config)
        selective_revision=6;mouse_capture_api=2;build_receipt_sha256=$profile.build_receipt_sha256;files=$profile.files
        preview_armed=$false;game_installation_modified=$false;game_launched=$false;live_kcd_compositing_verified=$false
    }
}
$fixtureOpen=$false;$fixtureCollision=$false
function Get-Process {
    if($fixtureOpen){return 123}
    # Simulate an unexpected receipt racing publication after the add-on swap.
    if($fixtureCollision -and [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq $fixtureCollision){
        PutFile (Join-Path $to 'installed.json') 'unowned'
    }
}
try{
    $pinSource=Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-pick.json'
    $oldHash=Digest $pinSource
    Require ($oldHash -ceq '54f0f248d9f41d81c68a48f6d93049f66388d397278f50ce8f3dd448c5ab69fa') 'Unexpected production pre-pick pin.'
    $fixtureProfile=Get-Content -LiteralPath $pinSource -Raw|ConvertFrom-Json
    $realExeHash=$fixtureProfile.tools_exe_sha256
    $fakeExe=Join-Path $fixtureBin 'KingdomCome.exe';PutFile $fakeExe 'fixture'
    $fixtureProfile.tools_exe_sha256=Digest $fakeExe
    $fixtureProfile.previous_bundle='runtime/base'
    MakeRecords $fixtureBin $fixtureProfile 'base'
    PutJson (Join-Path $base 'bundle.json') @{kind='minecome_hud_compositor_bundle_v1';files=$fixtureProfile.files}
    PutJson (Join-Path $base 'installed.json') @{kind='minecome_hud_install_v1';target_exe=$fakeExe;exe_sha256=$fixtureProfile.tools_exe_sha256;bundle=$base;files=$fixtureProfile.files}
    $fixtureProfile.previous_manifest_sha256=Digest (Join-Path $base 'bundle.json')
    $fixtureProfile.previous_receipt_sha256=Digest (Join-Path $base 'installed.json')
    MakeBundle $from $fixtureProfile 'before'
    [IO.File]::Copy($config,$frozen)
    # In the disposable copy only, substitute synthetic digests and the local fake tools directory.
    $library=[IO.File]::ReadAllText((Join-Path $PSScriptRoot 'GameplayHudProfile.ps1'))
    $library=$library.Replace($realExeHash,$fixtureProfile.tools_exe_sha256).Replace($oldHash,(Digest $frozen))
    PutFile (Join-Path $fixture 'scripts/GameplayHudProfile.ps1') ($library+"`n"+'function Get-MineComeGameplayToolsBin($Profile){return (Join-Path $script:mcGameplayRoot "bin")}')
    [IO.File]::Copy((Join-Path $PSScriptRoot 'Install-GameplayHud.ps1'),$installer)
    & $installer -Chat -BundleDirectory $from|Out-Null
    $oldReceipt=Join-Path $from 'installed.json';$oldDigest=Digest $oldReceipt
    $initial=Get-Content $oldReceipt -Raw|ConvertFrom-Json
    MakeBundle $to $fixtureProfile 'after'
    $newReceipt=Join-Path $to 'installed.json'
    $stamps=@{}
    foreach($pin in $fixtureProfile.files){
        if($pin.path -ceq $addon){continue}
        $file=Join-Path $fixtureBin $pin.path
        [IO.File]::SetLastWriteTimeUtc($file,[datetime]'2001-01-01Z')
        $stamps[$file]=[IO.File]::GetLastWriteTimeUtc($file)
    }
    & $installer @options -PreflightOnly|Out-Null
    Require (!(Test-Path $newReceipt) -and [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'before') 'Preflight wrote files.'
    $fixtureOpen=$true;Refuse {& $installer @options -PreflightOnly} 'Close KCD2';$fixtureOpen=$false
    foreach($folder in $fixtureBin,$from,$to){
        $arm=Join-Path $folder 'minecome-hud/addons/unknown.ini';PutFile $arm 'armed'
        Refuse {& $installer @options -PreflightOnly} 'unowned';[IO.File]::Delete($arm)
    }
    $stagedPath=Join-Path $to 'bundle.json'
    $staged=Get-Content $stagedPath -Raw|ConvertFrom-Json
    $staged.preview_armed=$true;PutJson $stagedPath $staged
    Refuse {& $installer @options -PreflightOnly} 'unarmed, staged'
    # Even internally consistent replacement pins must not authorize a different setting.
    $setting=Join-Path $to 'ReShade.ini';PutFile $setting 'different'
    $settingPin=@($fixtureProfile.files|Where-Object path -CEQ 'ReShade.ini')[0]
    $settingPin.bytes=9;$settingPin.sha256=Digest $setting;PutJson $config $fixtureProfile
    $staged.preview_armed=$false;$staged.files=$fixtureProfile.files;$staged.profile_sha256=Digest $config;PutJson $stagedPath $staged
    Refuse {& $installer @options -PreflightOnly} 'companion file changed'
    MakeBundle $to $fixtureProfile 'after'
    foreach($file in $oldReceipt,$frozen,(Join-Path $fixtureBin 'ReShade.ini'),(Join-Path $from $addon),(Join-Path $to 'dxgi.dll'),(Join-Path $initial.backup_directory $addon)){
        $original=[IO.File]::ReadAllText($file);$timestamp=[IO.File]::GetLastWriteTimeUtc($file)
        if($file -ceq $oldReceipt){PutFile $file ($original.Replace('"armed": false','"armed": true'));$why='unarmed chat'}
        elseif($file -ceq $frozen){PutFile $file ($original+' ');$why='pre-pick'}
        else{PutFile $file 'unexpected';$why='owned gameplay file differs'}
        Refuse {& $installer @options -PreflightOnly} $why
        PutFile $file $original;[IO.File]::SetLastWriteTimeUtc($file,$timestamp)
    }
    $fixtureCollision='after';Refuse {& $installer @options} 'verified backups retained';$fixtureCollision=$false
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'before' -and [IO.File]::ReadAllText($newReceipt) -ceq 'unowned') 'Automatic rollback failed.'
    [IO.File]::Delete($newReceipt)
    & $installer @options|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'after') 'Addon was not upgraded.'
    & $installer -Chat -BundleDirectory $to -Restore -PreflightOnly|Out-Null
    & $installer @options -Restore -PreflightOnly|Out-Null
    & $installer @options -Restore|Out-Null
    Require ((Digest $oldReceipt) -ceq $oldDigest -and !(Test-Path (Join-Path $from 'restored.json'))) 'Prior receipt was altered.'
    foreach($file in $stamps.Keys){Require ([IO.File]::GetLastWriteTimeUtc($file) -eq $stamps[$file]) "Companion replaced: $file"}
    [IO.File]::Copy($frozen,$config,$true)
    & $installer -Chat -BundleDirectory $from -Restore -PreflightOnly|Out-Null

    # Model the actual two-hop installation. The first add-on swap keeps
    # the complete six-file backup in the older transaction's evidence.
    $focusSource=Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-focus.json'
    $focusHash=Digest $focusSource
    Require ($focusHash -ceq '4c5ca5b3aa845d1014ee10248ba0046f681ad5e2532857d835e591bdb9dfccdd') 'Unexpected production pre-focus pin.'
    $frozenFocus=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-focus.json'
    $via=Join-Path $fixture 'runtime/hud-pick'
    MakeBundle $via $fixtureProfile 'picked'
    [IO.File]::Copy($config,$frozenFocus)
    $libraryPath=Join-Path $fixture 'scripts/GameplayHudProfile.ps1'
    PutFile $libraryPath ([IO.File]::ReadAllText($libraryPath).Replace($focusHash,(Digest $frozenFocus)))
    $firstHop=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$from;BundleDirectory=$via}
    & $installer @firstHop|Out-Null
    $middleReceipt=Join-Path $via 'installed.json'
    $middleHash=Digest $middleReceipt
    $mid=Get-Content -LiteralPath $middleReceipt -Raw|ConvertFrom-Json
    Require ($mid.backup_directory -ceq $initial.backup_directory -and $mid.addon_previous_receipt_sha256 -ceq $oldDigest) 'Lost original deployment receipt.'
    $to=Join-Path $fixture 'runtime/hud-focus'
    MakeBundle $to $fixtureProfile 'after'
    $newReceipt=Join-Path $to 'installed.json'
    $options=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$via;BundleDirectory=$to}
    & $installer @options -PreflightOnly|Out-Null
    Require (!(Test-Path $newReceipt) -and [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'picked') 'Two-hop preflight wrote files.'
    $middleBackup=Join-Path $mid.evidence "backup/$addon"
    foreach($file in $oldReceipt,$frozenFocus,$middleBackup,(Join-Path $initial.backup_directory 'ReShade.ini')){
        $original=[IO.File]::ReadAllText($file)
        PutFile $file ($original+' ')
        $why=if($file -ceq $oldReceipt){'Inherited chat upgrade receipt'}elseif($file -ceq $frozenFocus){'pre-focus'}else{'owned gameplay file differs'}
        Refuse {& $installer @options -PreflightOnly} $why
        PutFile $file $original
    }
    $arm=Join-Path $from 'minecome-hud/addons/unknown.ini';PutFile $arm 'armed'
    Refuse {& $installer @options -PreflightOnly} 'unowned';[IO.File]::Delete($arm)
    $original=[IO.File]::ReadAllText($middleReceipt)
    $mid.addon_previous_bundle=$via;PutJson $middleReceipt $mid
    Refuse {& $installer @options -PreflightOnly} 'Only pre-pick'
    $mid.PSObject.Properties.Remove('addon_previous_receipt_sha256');PutJson $middleReceipt $mid
    Refuse {& $installer @options -PreflightOnly} 'Invalid chat upgrade ancestry'
    PutFile $middleReceipt $original
    $fixtureCollision='after';Refuse {& $installer @options} 'verified backups retained';$fixtureCollision=$false
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'picked' -and [IO.File]::ReadAllText($newReceipt) -ceq 'unowned') 'Two-hop automatic rollback failed.'
    [IO.File]::Delete($newReceipt)
    & $installer @options|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'after') 'Two-hop upgrade failed.'
    & $installer -Chat -BundleDirectory $to -Restore -PreflightOnly|Out-Null
    Refuse {& $installer -Chat -BundleDirectory $to -PreviousBundleDirectory $from -UpgradeAddon -Restore -PreflightOnly} 'rollback chain differs'

    # Reproduce the installed focus -> pick -> original chain. Every receipt
    # and add-on undo copy must refer to its exact immediate predecessor.
    $recoverySource=Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-recovery.json'
    $recoveryHash=Digest $recoverySource
    Require ($recoveryHash -ceq 'f624096b8e7c27455d5300cd93d83589c3b3c5f4766bea6d0be3d13d2d4a850a') 'Unexpected production pre-recovery pin.'
    $frozenRecovery=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-recovery.json'
    [IO.File]::Copy($config,$frozenRecovery)
    PutFile $libraryPath ([IO.File]::ReadAllText($libraryPath).Replace($recoveryHash,(Digest $frozenRecovery)))
    $focusBundle=$to;$focusReceipt=$newReceipt;$focusDigest=Digest $focusReceipt
    $focus=Get-Content -LiteralPath $focusReceipt -Raw|ConvertFrom-Json
    $focusBackup=Join-Path $focus.evidence "backup/$addon"
    $to=Join-Path $fixture 'runtime/hud-recovery';MakeBundle $to $fixtureProfile 'recovered'
    $thirdHop=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$focusBundle;BundleDirectory=$to}
    $newReceipt=Join-Path $to 'installed.json'
    & $installer @thirdHop -PreflightOnly|Out-Null
    Require (!(Test-Path $newReceipt) -and [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'after') 'Three-hop preflight wrote files.'
    foreach($file in $oldReceipt,$middleReceipt,$frozenRecovery,$middleBackup,$focusBackup){
        $original=[IO.File]::ReadAllText($file);PutFile $file ($original+' ')
        $why=if($file -in $oldReceipt,$middleReceipt){'Inherited chat upgrade receipt'}elseif($file -ceq $frozenRecovery){'pre-recovery'}else{'owned gameplay file differs'}
        Refuse {& $installer @thirdHop -PreflightOnly} $why
        PutFile $file $original
    }
    $original=[IO.File]::ReadAllText($focusReceipt)
    $focus.addon_previous_bundle=$focusBundle;PutJson $focusReceipt $focus
    Refuse {& $installer @thirdHop -PreflightOnly} 'Only pre-focus or pre-pick'
    $focus.addon_previous_bundle=$from;$focus.addon_previous_receipt_sha256=$oldDigest;PutJson $focusReceipt $focus
    Refuse {& $installer @thirdHop -PreflightOnly} 'owned gameplay file differs'
    PutFile $focusReceipt $original
    $fixtureCollision='recovered';Refuse {& $installer @thirdHop} 'verified backups retained';$fixtureCollision=$false
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'after' -and [IO.File]::ReadAllText($newReceipt) -ceq 'unowned') 'Three-hop automatic rollback failed.'
    [IO.File]::Delete($newReceipt)
    & $installer @thirdHop|Out-Null
    $recovered=Get-Content -LiteralPath $newReceipt -Raw|ConvertFrom-Json
    Require ($recovered.backup_directory -ceq $initial.backup_directory -and $recovered.addon_previous_receipt_sha256 -ceq $focusDigest -and
        [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'recovered') 'Three-hop install lost its predecessor or baseline.'
    & $installer -Chat -BundleDirectory $to -Restore -PreflightOnly|Out-Null
    # Full recovery -> focus -> pick -> baseline, including a forced
    # collision during the swap and an exact one-file undo.
    $relaunchHash=Digest (Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-relaunch.json')
    Require ($relaunchHash -ceq '5502c39b160f7c8a09ea8323d0f466a6445dff82c7c9989ecec615b19921cebb') 'Unexpected production pre-relaunch pin.'
    $frozenRelaunch=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-relaunch.json'
    [IO.File]::Copy($config,$frozenRelaunch)
    PutFile $libraryPath ([IO.File]::ReadAllText($libraryPath).Replace($relaunchHash,(Digest $frozenRelaunch)))
    $recoveryBundle=$to;$recoveryReceipt=$newReceipt;$recoveryDigest=Digest $recoveryReceipt
    $to=Join-Path $fixture 'runtime/hud-relaunch';MakeBundle $to $fixtureProfile 'relaunch'
    $fourthHop=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$recoveryBundle;BundleDirectory=$to}
    $fourthReceipt=Join-Path $to 'installed.json'
    & $installer @fourthHop -PreflightOnly|Out-Null
    Require (!(Test-Path $fourthReceipt) -and (Digest $recoveryReceipt) -ceq $recoveryDigest) 'Relaunch preflight modified history.'
    foreach($file in $oldReceipt,$focusReceipt,$frozenRelaunch,(Join-Path $recovered.evidence "backup/$addon")){
        $original=[IO.File]::ReadAllText($file);PutFile $file ($original+' ')
        $why=if($file -in $oldReceipt,$focusReceipt){'Inherited chat upgrade receipt'}elseif($file -ceq $frozenRelaunch){'pre-relaunch'}else{'owned gameplay file differs'}
        Refuse {& $installer @fourthHop -PreflightOnly} $why
        PutFile $file $original
    }
    $fixtureCollision='relaunch';Refuse {& $installer @fourthHop} 'verified backups retained';$fixtureCollision=$false
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'recovered' -and [IO.File]::ReadAllText($fourthReceipt) -ceq 'unowned') 'Relaunch rollback failed.'
    [IO.File]::Delete($fourthReceipt)
    & $installer @fourthHop|Out-Null
    $fourth=Get-Content -LiteralPath $fourthReceipt -Raw|ConvertFrom-Json
    Require ($fourth.backup_directory -ceq $initial.backup_directory -and $fourth.addon_previous_receipt_sha256 -ceq $recoveryDigest -and
        [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'relaunch') 'Four-hop install lost its predecessor or baseline.'
    # Keep the complete backup chain intact when adding stall recovery.
    $stallHash=Digest (Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-stall.json')
    Require ($stallHash -ceq '2f06194f3109eb4eba62f330d5b1024c07bd01b9e4f3307b72c5ae7fd20b55a8') 'Unexpected production pre-stall pin.'
    $frozenStall=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-stall.json'
    [IO.File]::Copy($config,$frozenStall)
    PutFile $libraryPath ([IO.File]::ReadAllText($libraryPath).Replace($stallHash,(Digest $frozenStall)))
    $relaunchBundle=$to;$relaunchDigest=Digest $fourthReceipt
    $to=Join-Path $fixture 'runtime/hud-stall';MakeBundle $to $fixtureProfile 'stall'
    $fifthHop=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$relaunchBundle;BundleDirectory=$to}
    $fifthReceipt=Join-Path $to 'installed.json'
    & $installer @fifthHop -PreflightOnly|Out-Null
    Require (!(Test-Path $fifthReceipt) -and (Digest $fourthReceipt) -ceq $relaunchDigest) 'Stall preflight modified history.'
    foreach($file in $oldReceipt,$recoveryReceipt,$frozenStall,(Join-Path $fourth.evidence "backup/$addon")){
        $original=[IO.File]::ReadAllText($file);PutFile $file ($original+' ')
        $why=if($file -in $oldReceipt,$recoveryReceipt){'Inherited chat upgrade receipt'}elseif($file -ceq $frozenStall){'pre-stall'}else{'owned gameplay file differs'}
        Refuse {& $installer @fifthHop -PreflightOnly} $why
        PutFile $file $original
    }
    $fixtureCollision='stall';Refuse {& $installer @fifthHop} 'verified backups retained';$fixtureCollision=$false
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'relaunch' -and [IO.File]::ReadAllText($fifthReceipt) -ceq 'unowned') 'Stall rollback failed.'
    [IO.File]::Delete($fifthReceipt)
    & $installer @fifthHop|Out-Null
    $fifth=Get-Content -LiteralPath $fifthReceipt -Raw|ConvertFrom-Json
    Require ($fifth.backup_directory -ceq $initial.backup_directory -and $fifth.addon_previous_receipt_sha256 -ceq $relaunchDigest -and
        [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'stall') 'Five-hop install lost its predecessor or baseline.'
    # The projection update has to swap the renderer and matching effect.
    $lensHash=Digest (Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-lens.json')
    Require ($lensHash -ceq '1953eb199543c90ed190e648ad76e1375ed6e17538069e85857e596bf75d642d') 'Unexpected production pre-lens pin.'
    $frozenLens=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-lens.json'
    [IO.File]::Copy($config,$frozenLens)
    PutFile $libraryPath ([IO.File]::ReadAllText($libraryPath).Replace($lensHash,(Digest $frozenLens)))
    $stallBundle=$to;$stallDigest=Digest $fifthReceipt
    $to=Join-Path $fixture 'runtime/hud-lens';MakeBundle $to $fixtureProfile 'lens'
    $sixthHop=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$stallBundle;BundleDirectory=$to}
    $sixthReceipt=Join-Path $to 'installed.json'
    $installedShader=Join-Path $fixtureBin $shader
    Require ([IO.File]::GetLastWriteTimeUtc($installedShader) -eq $stamps[$installedShader]) 'Prior upgrades replaced an unchanged effect.'
    [void]$stamps.Remove($installedShader)
    & $installer @sixthHop -PreflightOnly|Out-Null
    foreach($file in $installedShader,(Join-Path $to $shader),(Join-Path $stallBundle $shader)){
        $original=[IO.File]::ReadAllText($file);PutFile $file ($original+' ')
        Refuse {& $installer @sixthHop -PreflightOnly} 'owned gameplay file differs'
        PutFile $file $original
    }
    $fixtureCollision='lens';Refuse {& $installer @sixthHop} 'verified backups retained';$fixtureCollision=$false
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'stall' -and
        [IO.File]::ReadAllText($installedShader) -ceq $shader -and [IO.File]::ReadAllText($sixthReceipt) -ceq 'unowned') 'Partial renderer upgrade survived rollback.'
    [IO.File]::Delete($sixthReceipt)
    & $installer @sixthHop|Out-Null
    $sixth=Get-Content -LiteralPath $sixthReceipt -Raw|ConvertFrom-Json
    Require ($sixth.backup_directory -ceq $initial.backup_directory -and $sixth.addon_previous_receipt_sha256 -ceq $stallDigest -and
        [IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'lens' -and
        [IO.File]::ReadAllText($installedShader) -ceq 'paired-lens') 'Renderer pair or inherited baseline differs.'
    $preDialogue=Digest (Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-dialogue.json')
    Require ($preDialogue -ceq 'bcfdcf78a93d3cef643e79f73b51264f4883ce9967c1c71009706350a3543c18') 'Unexpected production pre-dialogue pin.'
    $frozenDialogue=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-dialogue.json'
    [IO.File]::Copy($config,$frozenDialogue)
    PutFile $libraryPath ([IO.File]::ReadAllText($libraryPath).Replace($preDialogue,(Digest $frozenDialogue)))
    $lensBundle=$to;$lensDigest=Digest $sixthReceipt
    $to=Join-Path $fixture 'runtime/hud-dialogue';MakeBundle $to $fixtureProfile 'dialogue'
    $talkHop=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$lensBundle;BundleDirectory=$to}
    & $installer @talkHop -PreflightOnly|Out-Null
    & $installer @talkHop|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'dialogue' -and
        [IO.File]::ReadAllText($installedShader) -ceq 'paired-lens') 'Dialogue swap changed the paired shader.'
    $prePortrait=Digest (Join-Path $PSScriptRoot '../config/hud-gameplay-chat-profile-v5-pre-portrait.json')
    Require ($prePortrait -ceq '43ab5ca4ec30056f69170f7d1f7ae492b295451541ff560875edd2ac8978bc5b') 'Unexpected production pre-portrait pin.'
    $frozenPortrait=Join-Path $fixture 'config/hud-gameplay-chat-profile-v5-pre-portrait.json'
    [IO.File]::Copy($config,$frozenPortrait)
    PutFile $libraryPath ([IO.File]::ReadAllText($libraryPath).Replace($prePortrait,(Digest $frozenPortrait)))
    $talkBundle=$to;$talkReceipt=Join-Path $to 'installed.json';$talkDigest=Digest $talkReceipt
    $to=Join-Path $fixture 'runtime/hud-portrait';MakeBundle $to $fixtureProfile 'portrait'
    $portraitHop=@{Chat=$true;UpgradeAddon=$true;PreviousBundleDirectory=$talkBundle;BundleDirectory=$to}
    & $installer @portraitHop -PreflightOnly|Out-Null
    & $installer @portraitHop|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'portrait' -and
        [IO.File]::ReadAllText($installedShader) -ceq 'paired-portrait') 'Portrait shader and addon must arrive together.'
    & $installer @portraitHop -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'dialogue' -and
        [IO.File]::ReadAllText($installedShader) -ceq 'paired-lens' -and
        (Digest $talkReceipt) -ceq $talkDigest) 'Portrait rollback failed.'
    [IO.File]::Copy($frozenPortrait,$config,$true)
    $to=$talkBundle
    & $installer @talkHop -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'lens' -and
        (Digest $sixthReceipt) -ceq $lensDigest) 'Dialogue rollback failed.'
    [IO.File]::Copy($frozenDialogue,$config,$true)
    $to=$lensBundle
    $oldShader=Join-Path $sixth.evidence "backup/$shader"
    PutFile $oldShader 'broken'
    Refuse {& $installer @sixthHop -Restore -PreflightOnly} 'owned gameplay file differs'
    PutFile $oldShader $shader
    & $installer @sixthHop -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'stall' -and
        [IO.File]::ReadAllText($installedShader) -ceq $shader -and (Digest $fifthReceipt) -ceq $stallDigest) 'Renderer pair rollback failed.'
    [IO.File]::Copy($frozenLens,$config,$true)
    $to=$stallBundle
    & $installer @fifthHop -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'relaunch' -and (Digest $fourthReceipt) -ceq $relaunchDigest) 'Relaunch rollback failed.'
    [IO.File]::Copy($frozenStall,$config,$true)
    $to=$relaunchBundle
    & $installer @fourthHop -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'recovered' -and (Digest $recoveryReceipt) -ceq $recoveryDigest) 'Recovery rollback failed.'
    [IO.File]::Copy($frozenRelaunch,$config,$true)
    $to=$recoveryBundle
    Refuse {& $installer -Chat -BundleDirectory $to -PreviousBundleDirectory $via -UpgradeAddon -Restore -PreflightOnly} 'rollback chain differs'
    & $installer @thirdHop -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'after' -and (Digest $focusReceipt) -ceq $focusDigest) 'Focus rollback failed.'
    [IO.File]::Copy($frozenRecovery,$config,$true)
    & $installer @options -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'picked' -and (Digest $middleReceipt) -ceq $middleHash) 'Did not restore immediate predecessor.'
    [IO.File]::Copy($frozenFocus,$config,$true)
    & $installer @firstHop -Restore|Out-Null
    Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $addon)) -ceq 'before' -and (Digest $oldReceipt) -ceq $oldDigest) 'Original rollback chain lost.'
    foreach($file in $stamps.Keys){Require ([IO.File]::GetLastWriteTimeUtc($file) -eq $stamps[$file]) "Companion replaced: $file"}

    # A straight install of the pre-focus profile has no prior add-on link.
    [IO.File]::Copy($frozen,$config,$true)
    & $installer -Chat -BundleDirectory $from -Restore|Out-Null
    $direct=Join-Path $fixture 'runtime/hud-pick-direct'
    MakeBundle $direct $fixtureProfile 'picked'
    & $installer -Chat -BundleDirectory $direct|Out-Null
    $to=Join-Path $fixture 'runtime/hud-focus-direct'
    MakeBundle $to $fixtureProfile 'after'
    & $installer -Chat -UpgradeAddon -PreviousBundleDirectory $direct -BundleDirectory $to|Out-Null
    & $installer -Chat -BundleDirectory $to -Restore|Out-Null
    foreach($pin in $fixtureProfile.files){
        Require ([IO.File]::ReadAllText((Join-Path $fixtureBin $pin.path)) -ceq 'base') 'Failed to restore complete baseline.'
    }
    Write-Output 'GAMEPLAY_HUD_ADDON_UPGRADE_PASS synthetic=true predecessors=pre-pick,pre-focus,pre-recovery,pre-relaunch,pre-stall,pre-lens,pre-dialogue,pre-portrait shader_changed=true inherited_backup=true companions_unchanged=4 auto_rollback=true explicit_rollback=true baseline_verified=true'
}finally{
    if((Test-Path -LiteralPath $fixture) -and [IO.Path]::GetDirectoryName([IO.Path]::GetFullPath($fixture)) -ieq [IO.Path]::GetTempPath().TrimEnd('\','/') -and
       [IO.Path]::GetFileName($fixture) -cmatch '^minecome-addon-[a-f0-9]{32}$'){Remove-Item -LiteralPath $fixture -Recurse -Force}
}
