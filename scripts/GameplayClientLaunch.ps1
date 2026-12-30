#Requires -Version 7.3
# Boot the locally resolved Fabric client without a long-lived Gradle parent.
# Only accept a plan from this offline invocation. Never cache a Play identity
# or evaluate command text read from a file or from build output.
# Keep build-only JIT tuning out of the long-lived Minecraft JVM. Respect
# custom Gradle, toolchain and VM settings and use the normal offline build
# on an unfamiliar JDK. The client plan is still resolved on each launch.
function Test-MineComeShortGradleBuild([string]$Release,[string]$Properties) {
    return ($Release -cmatch '(?m)^IMPLEMENTOR="Oracle Corporation"\r?$' -and
        $Release -cmatch '(?m)^JAVA_VERSION="(?:21|24)(?:\.[0-9]+)*"\r?$' -and
        $Properties -cmatch '(?m)^org\.gradle\.jvmargs=-Xmx2G\r?$' -and
        [regex]::Matches($Properties,'(?im)^\s*org\.gradle\.(jvmargs|java\.home)\b').Count -eq 1)
}
function Get-MineComeGradlePreparationOption([string]$Root,[string]$JavaHome) {
    if($env:GRADLE_OPTS -or $env:JAVA_OPTS -or $env:_JAVA_OPTIONS -or $env:JAVA_TOOL_OPTIONS -or $env:JDK_JAVA_OPTIONS){return}
    try {
        if([IO.File]::Exists((Join-Path $Root 'minecraft/.gradle-user-home/gradle.properties')) -or
           [IO.File]::Exists((Join-Path $Root 'minecraft/gradle/gradle-daemon-jvm.properties'))){return}
        $release=[IO.File]::ReadAllText((Join-Path $JavaHome 'release'))
        $properties=[IO.File]::ReadAllText((Join-Path $Root 'minecraft/gradle.properties'))
        if(Test-MineComeShortGradleBuild $release $properties){
            return '-Dorg.gradle.jvmargs=-Xmx2G -XX:TieredStopAtLevel=1'
        }
    }catch [IO.IOException]{return}
    catch [UnauthorizedAccessException]{return}
}

function ConvertFrom-MineComeClientPlan {
    param([string]$Payload,[string]$Root,[string]$InstanceDirectory,[string]$Run,
          [string]$Capture,[int]$TargetPid,[string]$TargetStart,[long]$Expires,[string]$StandaloneFixture)
    if($Run -cnotmatch '^[a-f0-9]{32}$' -or !$Payload -or $Payload.Length -gt 49152){
        throw 'Invalid gameplay launch data.'
    }
    $json=[Text.UTF8Encoding]::new($false,$true).GetString([Convert]::FromBase64String($Payload))
    $plan=$json|ConvertFrom-Json -Depth 4
    if($plan.instance -ine $InstanceDirectory -or $plan.main -cne 'net.fabricmc.devlaunchinjector.Main' -or
       $plan.args -isnot [array] -or $plan.args.Count -ne 2 -or $plan.args[0] -cne '--username' -or
       $plan.args[1] -cne 'MineComeLab' -or $plan.vm -isnot [array] -or $plan.vm.Count -gt 96){
        throw 'Unexpected gameplay client, instance or offline player.'
    }
    $argFile=Join-Path $Root 'minecraft/build/loom-cache/argFiles/runClient'
    $heap=if($StandaloneFixture){'-Xmx2g'}else{'-Xmx4g'}
    $required=@("@$argFile",'--enable-native-access=ALL-UNNAMED','-Xms256m',$heap,
        '-Dfabric.dli.env=client','-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient',
        '-Dminecome.gameplay=true',"-Dminecome.root=$Root","-Dminecome.hudStreamRun=$Run",
        "-Dminecome.hudStreamDirectory=$Capture","-Dminecome.hudStreamTargetPid=$TargetPid",
        "-Dminecome.hudStreamTargetStart=$TargetStart","-Dminecome.hudStreamExpiresUtcMs=$Expires")
    if($StandaloneFixture){
        $required+=@('-Dminecome.gameplayStandalone=true',"-Dminecome.gameplayFixture=$StandaloneFixture")
    }
    $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach($v in $plan.vm){
        if($v -isnot [string] -or $v -match '[\x00-\x1f]' -or
           ($v -cnotin $required -and $v -cnotmatch '^-D(?:minecome\.[A-Za-z0-9]+|fabric\.dli\.config|file\.encoding)=|^-Duser\.(?:country|language|variant)(?:=|$)') -or
           !$seen.Add(($v -split '=',2)[0])){throw 'Unexpected or duplicate Fabric VM option.'}
    }
    foreach($v in $required){if($plan.vm -cnotcontains $v){throw 'Incomplete gameplay launch identity.'}}
    if(!$seen.Contains('-Dfabric.dli.config')){throw 'Missing Loom launch configuration.'}
    return $plan
}
