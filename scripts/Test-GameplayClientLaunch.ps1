#Requires -Version 7.3
# The launch parser receives just one line from the current offline build.
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayClientLaunch.ps1')
$root=Join-Path $PSScriptRoot 'Test project'
$instance=Join-Path $root 'runtime/gameplay/copy'
$capture=Join-Path $root 'runtime/evidence/play/capture'
$run=[guid]::NewGuid().ToString('N')
$identity=@{Root=$root;InstanceDirectory=$instance;Run=$run;Capture=$capture;TargetPid=509;TargetStart='137912';Expires=12345678}
$file=Join-Path $root 'minecraft/build/loom-cache/argFiles/runClient'
$vm=@("@$file","-Dfabric.dli.config=$root/launch.cfg",'-Dfabric.dli.env=client',
    '-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient','--enable-native-access=ALL-UNNAMED',
    '-Xms256m','-Xmx4g','-Dminecome.gameplay=true',"-Dminecome.root=$root",
    "-Dminecome.hudStreamDirectory=$capture","-Dminecome.hudStreamRun=$run",
    '-Dminecome.hudStreamTargetPid=509','-Dminecome.hudStreamTargetStart=137912',
    '-Dminecome.hudStreamExpiresUtcMs=12345678','-Duser.variant','-Duser.country=GB',
    '-Dfile.encoding=UTF-8','-Dminecome.playLaunch=510-137995','-Dminecome.gameplayHiddenStart=true')
$launch=@{instance=$instance;main='net.fabricmc.devlaunchinjector.Main';args=@('--username','MineComeLab');vm=$vm}
function Get-LaunchData($Data){
    [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes(($Data|ConvertTo-Json -Depth 5 -Compress)))
}
$release='IMPLEMENTOR="Oracle Corporation"'+[Environment]::NewLine+'JAVA_VERSION="24"'
$defaults='org.gradle.jvmargs=-Xmx2G'
if(!(Test-MineComeShortGradleBuild $release $defaults) -or
    !(Test-MineComeShortGradleBuild ($release.Replace('"24"','"21.0.7"')) $defaults) -or
    (Test-MineComeShortGradleBuild ($release.Replace('"24"','"240"')) $defaults) -or
    (Test-MineComeShortGradleBuild '' $defaults) -or
    (Test-MineComeShortGradleBuild ($release.Replace('Oracle','Other')) $defaults) -or
    (Test-MineComeShortGradleBuild $release ($defaults+' -Xss2M')) -or
    (Test-MineComeShortGradleBuild $release ($defaults+"`n org.gradle.java.home=other")) -or
    (Test-MineComeShortGradleBuild $release ($defaults+"`n"+$defaults))){
    throw 'Build JVM override would affect an unexpected configuration.'
}
$script:checks=0
function Assert-BadLaunchData([string]$Payload){
    try{$null=ConvertFrom-MineComeClientPlan -Payload $Payload @identity}
    catch{$script:checks++;return}
    throw 'Admitted an invalid client plan.'
}
$valid=ConvertFrom-MineComeClientPlan -Payload (Get-LaunchData $launch) @identity
if(($valid.vm -join '|') -cne ($vm -join '|') -or $valid.instance -cne $instance){throw 'The launch options changed.'}
foreach($item in @('','invalid',('0'*49153))){Assert-BadLaunchData $item}
foreach($key in @('main','instance','args','vm')){
    $bad=$launch.Clone();$bad[$key]='other'
    Assert-BadLaunchData (Get-LaunchData $bad)
}
foreach($item in @('-XX:TieredStopAtLevel=1','-Dorg.gradle.jvmargs=-Xmx2G','-Xmx12g','-Dminecome.hudStreamTargetPid=501','-jar','--class-path','@extra','-Dminecome.gameplay=true',
                   '-Duser.variant=two','--username','-Dfabric.dli.main=unexpected','-Dother.setting=true',
                   ('-Dminecome.option=value'+[char]10+'outside'),'--add-opens','-Djava.library.path=test')){
    $bad=$launch.Clone();$bad.vm=$vm+$item
    Assert-BadLaunchData (Get-LaunchData $bad)
}
foreach($item in $vm[0..13]){
    $bad=$launch.Clone();$bad.vm=@($vm|Where-Object {$_ -cne $item})
    Assert-BadLaunchData (Get-LaunchData $bad)
}
$bad=$launch.Clone();$bad.args=@('--username','another')
Assert-BadLaunchData (Get-LaunchData $bad)
$bad=$launch.Clone();$bad.args=@('--username','MineComeLab','--another')
Assert-BadLaunchData (Get-LaunchData $bad)
$bad=$launch.Clone();$bad.vm=@($vm -replace $run,[guid]::NewGuid().ToString('N'))
Assert-BadLaunchData (Get-LaunchData $bad)
$isolated=$launch.Clone()
$isolated.vm=@($vm -replace '^-Xmx4g$','-Xmx2g'|Where-Object {$_ -notmatch '^-Dminecome.playLaunch='})+
    @('-Dminecome.gameplayStandalone=true','-Dminecome.gameplayFixture=stonecutting')
$payload=Get-LaunchData $isolated
Assert-BadLaunchData $payload
$valid=ConvertFrom-MineComeClientPlan -Payload $payload @identity -StandaloneFixture 'stonecutting'
if(($valid.vm -join '|') -cne ($isolated.vm -join '|')){throw 'Fixture options changed.'}
foreach($item in @('-Xmx2g','-Dminecome.gameplayStandalone=true','-Dminecome.gameplayFixture=stonecutting')){
    $bad=$isolated.Clone();$bad.vm=@($isolated.vm|Where-Object {$_ -cne $item})
    try{$null=ConvertFrom-MineComeClientPlan -Payload (Get-LaunchData $bad) @identity -StandaloneFixture 'stonecutting'}
    catch{$script:checks++;continue}
    throw "Isolated launch missing $item."
}
Write-Output "GAMEPLAY_CLIENT_PLAN_PASS valid=2 rejected=$script:checks no_launch=true"
