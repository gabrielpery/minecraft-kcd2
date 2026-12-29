#Requires -Version 7.3
# Run after Gradle testClasses. Exercise the actual host writer and guest
# reader against one rapidly replaced file. No game, desktop or network.
[CmdletBinding()]
param([ValidateRange(1000,30000)][int]$Replacements=6500,[string]$JavaHome='C:/Program Files/Java/jdk-24')
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayTerrainHost.ps1')
$root=Split-Path -Parent $PSScriptRoot
$java=Join-Path $JavaHome 'bin/java.exe'
$build=Join-Path $root 'minecraft/build/classes/java'
foreach($path in 'main/dev/minecome/terrain/GameplayTerrainAdmission$TileReader.class','test/dev/minecome/terrain/GameplayScenerySharingReader.class'){
    if(![IO.File]::Exists((Join-Path $build $path))){throw 'Run Gradle testClasses in minecraft first.'}
}
$run=[guid]::NewGuid().ToString('N')
$dir=Join-Path $root "runtime/evidence/scenery-sharing-$run"
[void](New-Item -ItemType Directory -Path $dir)
$file=Join-Path $dir 'host-scenery.json'
$packet=[ordered]@{schema=1;run=$run;event='scenery';result='sampled';active=$true;timers_cancelled=$true;sample=1
    center=[ordered]@{x=120.125;y=2040;z=56};mask=2;ray_count=64;lower=('032'+'000'*30+'dac');upper=('abc'*32)}
$wire=$packet|ConvertTo-Json -Compress -Depth 5
$relay=[MineCome.Probes.GameplayTerrainReader+SceneryRelay]::new($file,$run,[guid]::NewGuid().ToString(),$run,('a'*64),123,'133456789012345678',120,2040,56)
$relay.Publish($wire,100001)
$target=$Replacements+1
$argsList=@('-Xmx80m','-XX:ActiveProcessorCount=2','-cp',('"{0}/main;{0}/test"' -f $build),'dev.minecome.terrain.GameplayScenerySharingReader',$target)
$reader=Start-Process -FilePath $java -ArgumentList $argsList -WorkingDirectory $dir -WindowStyle Hidden -PassThru `
    -RedirectStandardOutput (Join-Path $dir 'reader.log') -RedirectStandardError (Join-Path $dir 'reader-errors.log')
try{
    $wait=[Diagnostics.Stopwatch]::StartNew()
    while(![IO.File]::Exists((Join-Path $dir 'reader.ready'))){
        if($reader.HasExited -or $wait.Elapsed.TotalSeconds -gt 15){throw "Sharing reader did not start. See $dir"}
        Start-Sleep -Milliseconds 10
    }
    for($i=2;$i -le $target;$i++){
        $relay.Publish($wire.Replace('"sample":1,',('"sample":'+$i+',')),100000+$i)
        if($relay.Pending){
            # Simulate the next worker tick, never retry a failed sample as new.
            Start-Sleep -Milliseconds 5
            $relay.Retry(100001+$i)
        }
    }
}finally{
    [IO.File]::WriteAllText((Join-Path $dir 'writer.done'),$run)
    try{
        if(!$reader.WaitForExit(10000)){throw "Sharing reader did not close. See $dir"}
        $code=$reader.ExitCode
    }finally{$reader.Dispose()}
}
Get-Content -LiteralPath (Join-Path $dir 'reader.log')
if($code -ne 0 -or $relay.Pending -or $relay.Abandoned -or $relay.Published -ne $target -or
   $relay.Nonempty -ne $target -or [IO.File]::Exists("$file.$run.tmp")){throw "Incomplete scenery sharing check. See $dir"}
Write-Output "SCENERY_SHARING_PASS replacements=$Replacements retries=$($relay.Retries) recovered=$($relay.Recovered) deferred=$($relay.Deferred) evidence=$dir"
