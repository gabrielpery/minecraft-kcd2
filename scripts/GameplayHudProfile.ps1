#Requires -Version 5.1
# Exact tools-only gameplay staging/installation helpers. No game or file changes.
$script:mcGameplayRoot=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$script:mcGameplayFiles=@('dxgi.dll','ReShade.ini','MineComeHudPreset.ini','ReShade-LICENSE.txt','minecome-hud/addons/MineComeHudCompositor.addon64','minecome-hud/shaders/MineComeHud.fx')
function Resolve-MineComeGameplayPath([string]$Path,[switch]$InRuntime){
    $full=[IO.Path]::GetFullPath($Path);$cursor=$full
    while($cursor){if((Test-Path -LiteralPath $cursor) -and ((Get-Item -LiteralPath $cursor -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)){throw "Linked gameplay path refused: $cursor"};$cursor=[IO.Path]::GetDirectoryName($cursor)}
    if($InRuntime -and -not $full.StartsWith((Join-Path $script:mcGameplayRoot 'runtime')+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Gameplay staging/receipts must stay in workspace runtime.'}
    return $full
}
function Resolve-MineComeSurvivalInstance([string]$InstanceDirectory){
    if(!$InstanceDirectory){$InstanceDirectory=Join-Path $script:mcGameplayRoot 'runtime/gameplay/survival/instance'}
    $full=(Resolve-MineComeGameplayPath $InstanceDirectory -InRuntime).TrimEnd([IO.Path]::DirectorySeparatorChar)
    $play=Join-Path $script:mcGameplayRoot 'runtime/gameplay/play/instance'
    if($full -ieq (Join-Path $script:mcGameplayRoot 'runtime') -or (Test-Path -LiteralPath $full -PathType Leaf)){
        throw 'Use an instance directory inside runtime for Survival.'
    }
    # Windows also accepts a trailing dot or space on individual components.
    # Reject ambiguous names and links before opening any save or identity file.
    if($full.Substring($script:mcGameplayRoot.Length) -match '[. ]([\\/]|$)|:' -or
       $full.Equals($play,[StringComparison]::OrdinalIgnoreCase) -or
       $full.StartsWith($play+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){
        throw 'Survival requires its own instance outside the normal Play save. Omit -InstanceDirectory to use the separate Survival world.'
    }
    $null=Resolve-MineComeGameplayPath (Join-Path $full 'saves/MineCome-Gameplay') -InRuntime
    return $full
}
function Get-MineComeGameplayHash([string]$Path){$null=Resolve-MineComeGameplayPath $Path;return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()}
function Read-MineComeGameplayJson([string]$Path){$null=Resolve-MineComeGameplayPath $Path;if((Get-Item -LiteralPath $Path).Length -gt 1MB){throw "Oversized gameplay metadata: $Path"};return (Get-Content -LiteralPath $Path -Raw|ConvertFrom-Json)}
function Write-MineComeGameplayJson([string]$Path,$Value,[switch]$Compact){
    $null=Resolve-MineComeGameplayPath $Path -InRuntime
    $bytes=[Text.UTF8Encoding]::new($false).GetBytes(($Value|ConvertTo-Json -Depth 12 -Compress:$Compact)+"`n")
    $file=[IO.FileStream]::new($Path,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::Read)
    try{$file.Write($bytes,0,$bytes.Length);$file.Flush($true)}finally{$file.Dispose()}
}
function Assert-MineComeGameplayRecords($Records){
    if(@($Records).Count -ne 6 -or ((@($Records|ForEach-Object{$_.path})|Sort-Object)-join '|') -cne (($script:mcGameplayFiles|Sort-Object)-join '|')){throw 'Expected exactly the six known HUD file paths.'}
    foreach($r in $Records){if($r.sha256 -cnotmatch '^[0-9a-f]{64}$' -or $r.bytes -lt 1 -or $r.bytes -gt 64MB){throw 'Invalid gameplay file hash/size.'}}
}
function Assert-MineComeGameplayFile([string]$Path,$Record){
    $null=Resolve-MineComeGameplayPath $Path
    if(-not(Test-Path -LiteralPath $Path -PathType Leaf) -or (Get-Item -LiteralPath $Path).Length -ne $Record.bytes -or (Get-MineComeGameplayHash $Path) -cne $Record.sha256){throw "Exact owned gameplay file differs: $Path"}
}
function Get-MineComeChatPredecessor([string]$Hash){
    # Only these exact snapshots can be the source of a chat add-on swap.
    if($Hash -ceq '54f0f248d9f41d81c68a48f6d93049f66388d397278f50ce8f3dd448c5ab69fa'){return 'pre-pick'}
    if($Hash -ceq '4c5ca5b3aa845d1014ee10248ba0046f681ad5e2532857d835e591bdb9dfccdd'){return 'pre-focus'}
    if($Hash -ceq 'f624096b8e7c27455d5300cd93d83589c3b3c5f4766bea6d0be3d13d2d4a850a'){return 'pre-recovery'}
    if($Hash -ceq '5502c39b160f7c8a09ea8323d0f466a6445dff82c7c9989ecec615b19921cebb'){return 'pre-relaunch'}
    if($Hash -ceq '2f06194f3109eb4eba62f330d5b1024c07bd01b9e4f3307b72c5ae7fd20b55a8'){return 'pre-stall'}
    if($Hash -ceq '1953eb199543c90ed190e648ad76e1375ed6e17538069e85857e596bf75d642d'){return 'pre-lens'}
    if($Hash -ceq 'bcfdcf78a93d3cef643e79f73b51264f4883ce9967c1c71009706350a3543c18'){return 'pre-dialogue'}
    if($Hash -ceq '43ab5ca4ec30056f69170f7d1f7ae492b295451541ff560875edd2ac8978bc5b'){return 'pre-portrait'}
    throw 'Expected a frozen pre-pick, pre-focus, pre-recovery, pre-relaunch, pre-stall, pre-lens, pre-dialogue or pre-portrait chat profile hash.'
}
function Get-MineComeGameplayProfilePath([switch]$Movement,[switch]$Blocks,[switch]$Chat,[switch]$PrePick,[switch]$PreFocus,[switch]$PreRecovery,[switch]$PreRelaunch,[switch]$PreStall,[switch]$PreLens,[switch]$PreDialogue,[switch]$PrePortrait){
    if($PrePick -or $PreFocus -or $PreRecovery -or $PreRelaunch -or $PreStall -or $PreLens -or $PreDialogue -or $PrePortrait){
        if(!$Chat -or $Movement -or $Blocks -or ([int][bool]$PrePick+[int][bool]$PreFocus+[int][bool]$PreRecovery+[int][bool]$PreRelaunch+[int][bool]$PreStall+[int][bool]$PreLens+[int][bool]$PreDialogue+[int][bool]$PrePortrait) -ne 1){throw 'Select one frozen chat profile only.'}
        $version=if($PrePick){'pre-pick'}elseif($PreFocus){'pre-focus'}elseif($PreRecovery){'pre-recovery'}elseif($PreRelaunch){'pre-relaunch'}elseif($PreStall){'pre-stall'}elseif($PreLens){'pre-lens'}elseif($PreDialogue){'pre-dialogue'}else{'pre-portrait'}
        $path=Join-Path $script:mcGameplayRoot "config/hud-gameplay-chat-profile-v5-$version.json"
        if((Get-MineComeChatPredecessor (Get-MineComeGameplayHash $path)) -cne $version){throw "Expected the exact $version chat profile."}
        return $path
    }
    return (Join-Path $script:mcGameplayRoot $(if($Chat){'config/hud-gameplay-chat-profile-v5.json'}elseif($Blocks){'config/hud-gameplay-blocks-profile-v5.json'}elseif($Movement){'config/hud-gameplay-movement-profile-v5.json'}else{'config/hud-gameplay-profile-v5.json'}))
}
function Get-MineComeGameplayInputProtocol($Profile){
    if($Profile.kind -ceq 'minecome_gameplay_chat_hud_profile_v5'){return 6}
    if($Profile.kind -ceq 'minecome_gameplay_blocks_hud_profile_v5'){return 5}
    if($Profile.kind -ceq 'minecome_gameplay_movement_hud_profile_v5'){return 4}
    if($Profile.kind -ceq 'minecome_gameplay_hud_profile_v5'){return 3}
    throw 'Unknown gameplay profile protocol.'
}
function Get-MineComeGameplayProfile {
    param([switch]$Movement,[switch]$Blocks,[switch]$Chat)
    $profilePath=Get-MineComeGameplayProfilePath -Movement:$Movement -Blocks:$Blocks -Chat:$Chat;$p=Read-MineComeGameplayJson $profilePath
    $kind=if($Chat){'minecome_gameplay_chat_hud_profile_v5'}elseif($Blocks){'minecome_gameplay_blocks_hud_profile_v5'}elseif($Movement){'minecome_gameplay_movement_hud_profile_v5'}else{'minecome_gameplay_hud_profile_v5'}
    $arm=if($Chat){'minecome-hud/addons/MineComeHudGameplayChat.ini'}elseif($Blocks){'minecome-hud/addons/MineComeHudGameplayBlocks.ini'}elseif($Movement){'minecome-hud/addons/MineComeHudGameplayMovement.ini'}else{'minecome-hud/addons/MineComeHudGameplay.ini'}
    if($p.schema -ne 1 -or $p.kind -cne $kind -or $p.tools_exe_sha256 -cne 'a32d077e6b54e5cd0c5a5f3194f473779706ff266a711e4745ccdb598843340a' -or
       $p.upstream_commit -cne '18deaa52de0c425a78b329e9cb3c497281cd00ec' -or $p.arm_config_relative_path -cne $arm){throw 'Unknown gameplay profile.'}
    if($Chat -and $p.ui_input_protocol -ne 6){throw 'Chat profile requires input protocol 6.'}
    if($Blocks -and -not $Chat -and $p.ui_input_protocol -ne 5){throw 'Blocks profile requires input protocol 5.'}
    if($Movement -and -not $Blocks -and -not $Chat -and $p.ui_input_protocol -ne 4){throw 'Movement profile requires input protocol 4.'}
    Assert-MineComeGameplayRecords $p.files
    foreach($name in @('build_receipt_sha256','previous_manifest_sha256','previous_receipt_sha256')){if($p.$name -cnotmatch '^[0-9a-f]{64}$'){throw "Unfrozen gameplay pin: $name"}}
    foreach($name in @('build_receipt','addon_source','previous_bundle')){if([IO.Path]::IsPathRooted($p.$name) -or $p.$name -match '(^|[\\/])\.\.([\\/]|$)'){throw 'Profile path must be relative to this workspace.'}}
    if($p.PSObject.Properties['shader_source'] -and ([IO.Path]::IsPathRooted($p.shader_source) -or $p.shader_source -match '(^|[\\/])\.\.([\\/]|$)')){throw 'Shader source must stay relative to this workspace.'}
    return $p
}
function Get-MineComeGameplayToolsBin($Profile){
    $inventory=Read-MineComeGameplayJson (Join-Path $script:mcGameplayRoot 'runtime/environment.json')
    $tools=@($inventory.steam.relevant_apps|Where-Object{$_.role -eq 'official_tools' -and $_.installed -and $_.app_id -eq '2429020' -and $_.distribution -eq 'Steam'})
    if($tools.Count -ne 1){throw 'Expected one discovered official Steam tools installation.'}
    $bin=Resolve-MineComeGameplayPath (Join-Path $tools[0].install_path 'Bin/Win64ReleaseSteamLTO_DLL');$exe=Join-Path $bin 'KingdomCome.exe';$v=(Get-Item -LiteralPath $exe).VersionInfo
    if((Get-MineComeGameplayHash $exe) -cne $Profile.tools_exe_sha256 -or $v.FileVersion -ne '1.5.5.0' -or $v.ProductVersion -ne '1.5.5.0'){throw 'Unsupported tools executable; no changes performed.'}
    return $bin
}
function Get-MineComeGameplayArmFiles([string]$Bin){
    $addons=Resolve-MineComeGameplayPath (Join-Path $Bin 'minecome-hud/addons')
    foreach($f in @(Get-ChildItem -LiteralPath $addons -File -Force -ErrorAction Stop)){
        $null=Resolve-MineComeGameplayPath $f.FullName
        if($f.Name -ceq 'MineComeHudCompositor.addon64'){continue}
        # Old repeat-controller evidence has unique names and is never loaded as an arm.
        if($f.Name -cmatch '^MineComeHudWalkingRepeat(?:\.ini)?\.[a-f0-9]{32}\.(cleanup\.ini|retired\.ini|verification\.json)$'){continue}
        # A crash while archiving a receipt must not strand the next game.
        # No per-run receipt has the exact activation or add-on filename.
        if($f.Name -cmatch '\AMineComeHudGameplayChat\.ini\.[a-f0-9]{32}\.(?:retired\.ini(?:\.tmp)?|(?:verification\.json|cleanup\.ini)(?:\.[a-f0-9]{32}\.tmp)?)\z'){continue}
        $f
    }
}
function Assert-MineComeGameplayNoArms([string]$Bin,[string]$AllowedTemporaryPath,$AllowedTemporaryRecord){
    foreach($f in @(Get-MineComeGameplayArmFiles $Bin)){
        if($AllowedTemporaryPath -and $f.FullName -ieq $AllowedTemporaryPath){
            if(-not $AllowedTemporaryRecord -or $f.Name -cnotmatch '^MineComeHudCompositor\.addon64\.minecome-gameplay-[a-f0-9]{32}\.tmp$'){throw 'Invalid transaction temporary-file exception.'}
            Assert-MineComeGameplayFile $f.FullName $AllowedTemporaryRecord;continue
        }
        throw "Existing arm or unowned addon-directory file preserved: $($f.FullName)"
    }
}
function Get-MineComeGameplayRevision($Profile){
    if(!$Profile.PSObject.Properties['selective_revision']){return 5}
    if($Profile.selective_revision -is [string] -or $Profile.selective_revision -ne 6 -or
        $Profile.kind -cne 'minecome_gameplay_chat_hud_profile_v5' -or $Profile.ui_input_protocol -ne 6){
        throw 'Unsupported gameplay proxy profile.'
    }
    return 6
}
function Assert-MineComeGameplayBundle([string]$BundleDirectory,$Profile,[switch]$PrePick,[switch]$PreFocus,[switch]$PreRecovery,[switch]$PreRelaunch,[switch]$PreStall,[switch]$PreLens,[switch]$PreDialogue,[switch]$PrePortrait){
    $bundle=Resolve-MineComeGameplayPath $BundleDirectory -InRuntime;$m=Read-MineComeGameplayJson (Join-Path $bundle 'bundle.json')
    $inputProtocol=Get-MineComeGameplayInputProtocol $Profile
    $profilePath=Get-MineComeGameplayProfilePath -Movement:($inputProtocol -eq 4) -Blocks:($inputProtocol -eq 5) -Chat:($inputProtocol -eq 6) -PrePick:$PrePick -PreFocus:$PreFocus -PreRecovery:$PreRecovery -PreRelaunch:$PreRelaunch -PreStall:$PreStall -PreLens:$PreLens -PreDialogue:$PreDialogue -PrePortrait:$PrePortrait
    if($m.schema -ne 3 -or $m.kind -cne 'minecome_gameplay_hud_bundle_v3' -or $m.stream_protocol -ne 3 -or $m.ui_input_protocol -ne $inputProtocol -or $m.gameplay_keyboard_api -ne 5 -or
       $m.tools_only -ne $true -or $m.arm_config_relative_path -cne $Profile.arm_config_relative_path -or $m.profile_sha256 -cne (Get-MineComeGameplayHash $profilePath)){throw 'Gameplay bundle profile differs.'}
    if($m.selective_revision -ne (Get-MineComeGameplayRevision $Profile) -or $m.mouse_capture_api -ne 2 -or
       $m.build_receipt_sha256 -cne $Profile.build_receipt_sha256 -or
       (Get-MineComeGameplayHash (Join-Path $bundle 'proxy-build-receipt.json')) -cne $Profile.build_receipt_sha256){
        throw 'Gameplay proxy provenance differs.'
    }
    Assert-MineComeGameplayRecords $m.files
    foreach($r in $Profile.files){$record=@($m.files|Where-Object{$_.path -ceq $r.path})[0];if($record.sha256 -cne $r.sha256 -or $record.bytes -ne $r.bytes){throw "Gameplay bundle pin differs: $($r.path)"};Assert-MineComeGameplayFile (Join-Path $bundle $r.path) $r}
    if(Test-Path -LiteralPath (Join-Path $bundle $Profile.arm_config_relative_path)){throw 'Prepared gameplay bundle must remain unarmed.'}
    return $m
}
function Read-MineComeGameplayInstallationReceipt($bundle,$p,$m,$bin){
    $receipt=Read-MineComeGameplayJson (Join-Path $bundle 'installed.json')
    if($receipt.schema -ne 1 -or $receipt.kind -cne 'minecome_gameplay_hud_install_v1' -or $receipt.status -cne 'installed_unarmed' -or
       $receipt.profile_sha256 -cne $m.profile_sha256 -or $receipt.target_exe -ine (Join-Path $bin 'KingdomCome.exe') -or $receipt.bundle -ine $bundle -or
       (Test-Path -LiteralPath (Join-Path $bundle 'restored.json'))){throw 'Gameplay installation receipt does not match this deployment.'}
    Assert-MineComeGameplayRecords $receipt.files
    foreach($r in $p.files){$record=@($receipt.files|Where-Object{$_.path -ceq $r.path})[0];if($record.sha256 -cne $r.sha256 -or $record.bytes -ne $r.bytes){throw 'Installed receipt files differ from the gameplay profile.'}}
    return $receipt
}
function Get-MineComeGameplayInstallation {
    param([string]$BundleDirectory,[switch]$RequireUnarmed,[switch]$Movement,[switch]$Blocks,[switch]$Chat)
    if(-not $BundleDirectory){$BundleDirectory=Join-Path $script:mcGameplayRoot $(if($Chat){'runtime/hud-compositor-gameplay-chat'}elseif($Blocks){'runtime/hud-compositor-gameplay-blocks'}elseif($Movement){'runtime/hud-compositor-gameplay-movement'}else{'runtime/hud-compositor-gameplay'})}
    $p=Get-MineComeGameplayProfile -Movement:$Movement -Blocks:$Blocks -Chat:$Chat;$bundle=Resolve-MineComeGameplayPath $BundleDirectory -InRuntime;$m=Assert-MineComeGameplayBundle $bundle $p;$bin=Get-MineComeGameplayToolsBin $p
    $receipt=Read-MineComeGameplayInstallationReceipt $bundle $p $m $bin
    foreach($r in $p.files){Assert-MineComeGameplayFile (Join-Path $bin $r.path) $r}
    if(Test-Path -LiteralPath (Join-Path $bin 'dxgi.dll.minecome-disabled')){throw 'Conflicting disabled proxy preserved.'}
    if($RequireUnarmed){Assert-MineComeGameplayNoArms $bin}
    return [pscustomobject]@{Profile=$p;Manifest=$m;InstalledReceipt=$receipt;BundleDirectory=$bundle;ToolsExe=(Join-Path $bin 'KingdomCome.exe');ToolsBin=$bin}
}
