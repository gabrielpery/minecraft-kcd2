# Same KCD2 samples and local-clock conversion for the two-charge and dense chains.
function Get-MineComeTntDepthSamples {
 param([string]$Saved,[string]$Run,[long]$Start,[long]$End)
 $nativeLog=Join-Path $Saved 'native-hud.log'
 $localDay=[DateTimeOffset]::FromUnixTimeMilliseconds($Start).LocalDateTime.Date
 foreach($line in [IO.File]::ReadLines($nativeLog)){
  if($line -notmatch '^(\d{2}:\d{2}:\d{2}:\d{3}).*\[MineComeHudInput\] (\{.*\})$'){continue}
  $time=$Matches[1];$record=$Matches[2]|ConvertFrom-Json
  if(!$record.PSObject.Properties['event'] -or $record.event -cne 'host_depth' -or $record.run -cne $Run){continue}
  $clock=[DateTime]::ParseExact($time,'HH:mm:ss:fff',[Globalization.CultureInfo]::InvariantCulture).TimeOfDay
  $day=$localDay.Add($clock)
  if($day -lt [DateTimeOffset]::FromUnixTimeMilliseconds($Start).LocalDateTime.AddHours(-12)){$day=$day.AddDays(1)}
  $utc=[TimeZoneInfo]::ConvertTimeToUtc([DateTime]::SpecifyKind($day,[DateTimeKind]::Unspecified),[TimeZoneInfo]::Local)
  $ms=[DateTimeOffset]::new($utc).ToUnixTimeMilliseconds()
  if($ms -ge $Start -and $ms -le $End){
   [pscustomobject]@{
    utc_ms=$ms;composited=[long]$record.composited;reprojected=[long]$record.reprojected
    considered=[long]$record.considered
    empty_frames=if($record.PSObject.Properties['empty_frames']){$record.empty_frames}
   }
  }
 }
}

function Assert-MineComeBlastReceipts {
 param([string[]]$Ids,[array]$Completed,$Blast)
 if(@($Blast.explosions).Count -ne $Ids.Count){throw 'Incorrect number of guest blast receipts.'}
 if($completed.Count -ne $Ids.Count -or (@($completed.reply.explosion|Sort-Object -Unique).Count -ne $Ids.Count) -or
  (@($completed.reply.explosion|Sort-Object)-join '|') -cne (@($ids|Sort-Object)-join '|')){throw 'Primary and chain blast receipts are missing or duplicated.'}
 foreach($entry in $completed){
  $reply=$entry.reply
  $source=@($Blast.explosions|Where-Object {$_.explosion -ceq $reply.explosion -and $_.prepare_seq -eq $reply.prepare_seq})
  if($source.Count -ne 1 -or !$source[0].prepared -or $source[0].empty -eq $source[0].committed -or
     ($source[0].empty -and ($reply.operation -cne 'prepare' -or $reply.result -cne 'empty' -or $source[0].targets -ne 0 -or $reply.actors.Count -or $reply.outcomes.Count)) -or
     ($source[0].committed -and ($reply.operation -cne 'commit' -or $reply.result -cne 'applied' -or $source[0].targets -ne $reply.outcomes.Count))){
   throw 'Native and Minecraft TNT completion paths differ.'
  }
 }
}
