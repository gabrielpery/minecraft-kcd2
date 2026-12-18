# Match ReShade's compositor counters to the interval a Minecraft screen was open.
function Measure-GameplayScreenComposition {
 param([Parameter(Mandatory)][string]$NativeLog,[Parameter(Mandatory)][string]$Run,
       [Parameter(Mandatory)][long]$Start,[Parameter(Mandatory)][long]$End)
 if($End -le $Start -or $End-$Start -gt 120000){throw 'Invalid screen observation interval.'}
 $localStart=[DateTimeOffset]::FromUnixTimeMilliseconds($start).LocalDateTime
 $localEnd=[DateTimeOffset]::FromUnixTimeMilliseconds($end).LocalDateTime
 $depthSamples=@(foreach($line in [IO.File]::ReadLines($nativeLog)){
  if($line -match '^(\d{2}:\d{2}:\d{2}:\d{3}).*\[MineComeHudInput\] (\{.*\})$'){
   $time=$Matches[1];$record=$Matches[2]|ConvertFrom-Json
   if($record.PSObject.Properties['event'] -and $record.event -ceq 'host_depth' -and $record.run -ceq $Run){
    $clock=[DateTime]::ParseExact($time,'HH:mm:ss:fff',[Globalization.CultureInfo]::InvariantCulture).TimeOfDay
    # ReShade records only time of day, including when a screen spans midnight.
    $day=if($clock -lt $localStart.TimeOfDay){$localEnd.Date}else{$localStart.Date}
    $utc=[TimeZoneInfo]::ConvertTimeToUtc([DateTime]::SpecifyKind($day.Add($clock),[DateTimeKind]::Unspecified),[TimeZoneInfo]::Local)
    $ms=[DateTimeOffset]::new($utc).ToUnixTimeMilliseconds()
    if($ms -ge $start -and $ms -le $end){[pscustomobject]@{utc_ms=$ms;composited=[long]$record.composited;reprojected=[long]$record.reprojected;considered=[long]$record.considered}}
   }
  }
 })
 if($depthSamples.Count -lt 2){throw 'Missing two native world-pass samples during the workstation screen dwell.'}
 $composited=$depthSamples[-1].composited-$depthSamples[0].composited
 $reprojected=$depthSamples[-1].reprojected-$depthSamples[0].reprojected
 if($composited -lt 1 -or $reprojected -lt 1){throw 'Native world composition did not advance during the workstation screen dwell.'}
 [pscustomobject]@{samples=$depthSamples;composited=$composited;reprojected=$reprojected}
}
