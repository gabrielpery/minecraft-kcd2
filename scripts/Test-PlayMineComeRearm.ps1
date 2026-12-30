#Requires -Version 7.3
# Controller integration with a fake renderer. No game or user saves. Detailed host and guest close checks run in the evidence test.
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'PlayMineComeHelpers.ps1')
. (Join-Path $PSScriptRoot 'GameplayHudSessionGuard.ps1')
$root=[IO.Directory]::CreateTempSubdirectory('minecome-play-handoff-').FullName
$bin=Join-Path $root 'bin';$bundle=Join-Path $root 'bundle';$instance=Join-Path $root 'copy'
$armName='minecome-hud/addons/MineComeHudGameplayChat.ini'
$config=Join-Path $bin $armName;$log=Join-Path $bin 'ReShade.log'
$marker=Join-Path $instance 'saves/MineCome-Gameplay/minecome-world.json'
$world='321246b2-a431-4fdb-97f2-6fa58805d56d'
$start='134431049255997942'
$context=[pscustomobject]@{ProjectRoot=$root;GamePid=1240;GamePath=(Join-Path $bin 'tools.exe');GameStartedUtc=[datetime]::FromFileTimeUtc([long]$start)}
$write=(Get-Item Function:Write-HudRepeatNewFile).ScriptBlock
$checked=0;$generation=0;$gone=$true;$mutateAck=$false
function Require([bool]$Value,[string]$Why){if(!$Value){throw $Why};$script:checked++}
function Refuse([scriptblock]$Action,[string]$Why){
    $message=$null
    try{& $Action|Out-Null}catch{$message=$_.Exception.Message}
    Require ($message -and $message.Contains($Why)) "Expected refusal containing '$Why', observed '$message'."
}
function Record([string]$Path,$Data){[IO.File]::WriteAllText($Path,($Data|ConvertTo-Json -Compress))}
function Assert-MineComeProbeContext($Context){if($Context.GamePid -ne 1240){throw 'wrong host'}}
function Assert-MineComePlayRetirement($Directory,$Run,$TargetPid,$TargetStart){
    if($TargetPid -ne 1240 -or $TargetStart -cne $start -or !$Directory.EndsWith($Run)){throw 'wrong close context'}
}
function Test-MineComePlayProcessGone([int]$ProcessId,[long]$Started){return $gone -and $ProcessId -eq 555 -and $Started -gt [long]$start}
function Get-MineComeGameplayInstallation([string]$BundleDirectory,[switch]$Chat,[switch]$RequireUnarmed){
    if(!$Chat -or !$RequireUnarmed -or $BundleDirectory -cne $bundle){throw 'wrong installation'}
    Assert-MineComeGameplayNoArms $bin
    return [pscustomobject]@{ToolsExe=$context.GamePath;ToolsBin=$bin;Profile=@{arm_config_relative_path=$armName}}
}
function Write-HudRepeatNewFile([string]$Path,[byte[]]$Bytes) {
    & $write $Path $Bytes
    if(!$Path.EndsWith('.cleanup.ini')){return}
    $prefix=$Path.Substring(0,$Path.Length-'cleanup.ini'.Length)
    $data=[Text.Encoding]::ASCII.GetString($Bytes)
    $digest=Get-HudRepeatHash (Read-HudRepeatBytes ($prefix+'verification.json'))
    if(!$data.Contains("VerificationSha256=$digest") -or !$data.EndsWith("Verified=1`nAimedCleanup=1`nMovementRestored=1`nGuestCleanup=1`n")){throw 'wrong cleanup fields'}
    $n=if($mutateAck){$generation+1}else{$generation}
    $state=if($n -eq 64){'exhausted'}else{'idle'}
    $ack=$data.Substring(0,$data.IndexOf('Verified=1')).Replace('MineComeRearmCleanup','MineComeRearmRetired')+"Generation=$n`nState=$state`n"
    & $write ($prefix+'retired.ini') ([Text.Encoding]::ASCII.GetBytes($ack))
}
function Line([string]$Run,[string]$Event,[string]$Result) {
    return 'INFO | [MineComeHudInput] '+(@{schema=1;run=$Run;event=$Event;result=$Result}|ConvertTo-Json -Compress)+"`r`n"
}
function Sample([int]$Number){
    $script:generation=$Number
    $run=[guid]::NewGuid().ToString('N')
    $directory=Join-Path $root "runtime/evidence/gameplay-kcd-20261230-114533-$run"
    [void][IO.Directory]::CreateDirectory($directory)
    $identity=@{schema=1;target_pid=1240;target_start_filetime=$start;run=$run;instance=$instance}
    Record (Join-Path $directory 'verification.json') ($identity+@{kind='minecome_gameplay_kcd_session_v1';result='passed';failure=$null;smoke_seconds=0;normal_client_exit=$true})
    Record (Join-Path $directory 'play-launch.json') ($identity+@{kind='minecome_play_saved_v1';level='trosecko';bundle=$bundle;activation='parallel'})
    Record (Join-Path $directory 'gameplay-session.json') @{run=$run;world_id=$world}
    $producer=[long]$start+$Number*1000L
    [IO.File]::WriteAllText((Join-Path $directory 'arm.ini'),"[HudStream]`nSchema=3`nRun=$run`nTargetPid=1240`nTargetStart=$start`nProducerPid=555`nProducerStart=$producer`nExpiresUtcMs=1798717838696`n")
    $body=(Line $run arm accepted)+(Line $run play_generation "$Number.1240.$start")+(Line $run session_end closed)+(Line $run rearm retiring)
    [IO.File]::WriteAllText((Join-Path $directory 'native-hud.log'),$body)
    [IO.File]::AppendAllText($log,$body)
    return @{Run=$run;Directory=$directory;Instance=$instance;Bundle=$bundle;Context=$context}
}
function Consumed {Get-GameplayHudConsumedRun $context $bin $instance $bundle}
try{
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($config))
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($marker))
    Record (Join-Path $instance 'minecome-play-world.json') @{schema=1;kind='minecome_play_world_v1';level='trosecko'}
    Record $marker @{schema=1;kind='minecome_gameplay_world_v1';save='MineCome-Gameplay';world_id=$world}
    $first=Sample 1;$one=$first.Run
    Require ((Consumed) -ceq $one) 'Early run considered reusable.'
    $gone=$false;Refuse {Complete-MineComePlayHandoff @first} 'still running';$gone=$true
    $collision="$config.$one.cleanup.ini";[IO.File]::WriteAllText($collision,'unowned')
    Refuse {Complete-MineComePlayHandoff @first} 'Existing Play retirement'
    Require ([IO.File]::ReadAllText($collision) -ceq 'unowned') 'Overwrote an existing receipt.'
    [IO.File]::Delete($collision)
    Require (Complete-MineComePlayHandoff @first) 'First native handoff failed.'
    Require ((Consumed) -ceq $one) 'Disk acknowledgement alone authorized reuse.'
    [IO.File]::AppendAllText($log,(Line $one rearm idle))
    Require ($null -eq (Consumed)) 'Clean Play restart rejected.'
    Require ((Get-GameplayHudConsumedRun $context $bin) -ceq $one) 'Diagnostics permitted to reuse Play.'
    Require ((Get-GameplayHudConsumedRun $context $bin $instance "$bundle-other") -ceq $one) 'Different HUD was accepted.'
    Require ((Get-GameplayHudConsumedRun $context $bin "$instance-other" $bundle) -ceq $one) 'Different instance was accepted.'
    Refuse {Complete-MineComePlayHandoff @first} 'archive already exists'
    $second=Sample 2;$two=$second.Run
    Require ((Consumed) -ceq $two) 'Older save masked an active run.'
    Require (Complete-MineComePlayHandoff @second) 'A second client with a recycled PID failed.'
    [IO.File]::AppendAllText($log,(Line $two rearm idle))
    Require ($null -eq (Consumed)) 'Two retired sessions rejected.'
    $clean=[IO.File]::ReadAllText($log)
    foreach($changed in @($clean.Replace("2.1240.","3.1240."),($clean+(Line $two rearm idle)),
        $clean.Replace('retiring','cleanup_timeout'),$clean.Replace('idle','exhausted'),$clean.Replace('1.1240.','1.1241.'))){
        [IO.File]::WriteAllText($log,$changed)
        Require ((Consumed) -ceq $two) 'Broken generation chain accepted.'
    }
    [IO.File]::WriteAllText($log,$clean)
    $archive=Join-Path $first.Directory 'hud-retirement'
    foreach($file in 'verification.json','retired.ini','cleanup.ini'){
        $path=Join-Path $archive $file;$bytes=[IO.File]::ReadAllBytes($path)
        [IO.File]::AppendAllText($path,' ')
        Require ((Consumed) -ceq $two) 'Prior generation archive tampering missed.'
        [IO.File]::WriteAllBytes($path,$bytes)
    }
    $original=[IO.File]::ReadAllText($marker)
    [IO.File]::WriteAllText($marker,$original.Replace($world,[guid]::NewGuid().ToString()))
    Require ((Consumed) -ceq $two) 'Replacement world accepted.'
    [IO.File]::WriteAllText($marker,$original)
    $arm=Join-Path $first.Directory 'arm.ini';$bytes=[IO.File]::ReadAllBytes($arm)
    [IO.File]::Delete($arm);Refuse {Consumed} 'Missing Play arm'
    [IO.File]::WriteAllBytes($arm,$bytes)
    Require ($null -eq (Consumed)) 'Clean history no longer recognized.'
    $bad=Sample 3;$mutateAck=$true
    Refuse {Complete-MineComePlayHandoff @bad} 'differs from the verified session'
    Require ((Consumed) -ceq $bad.Run) 'Bad acknowledgement advanced a generation.'
    Assert-MineComeGameplayNoArms $bin
    foreach($name in $config,"$config.$one.dll","$config.$one.cleanup.ini.ini"){
        [IO.File]::WriteAllText($name,'unowned')
        Refuse {Assert-MineComeGameplayNoArms $bin} 'Existing arm'
        [IO.File]::Delete($name)
    }
    $mutateAck=$false;$last=Sample 64
    Require (!(Complete-MineComePlayHandoff @last)) 'Exhausted session collection reusable.'
    Write-Output "PLAY_REARM_PASS synthetic=true checks=$checked unverified_restart_preserved=true"
}finally{
    $path=[IO.Path]::GetFullPath($root)
    if([IO.Path]::GetDirectoryName($path) -ieq [IO.Path]::GetTempPath().TrimEnd('\','/') -and
        [IO.Path]::GetFileName($path) -cmatch '^minecome-play-handoff-[a-zA-Z0-9._-]+$'){
        Remove-Item -LiteralPath $path -Recurse -Force
    }
}
