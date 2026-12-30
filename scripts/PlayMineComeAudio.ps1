#Requires -Version 7.3
# A read-only check for Windows' per-app mixer. A missing device, unavailable
# COM support or an unknown session must never hold up or stop a Play session.
function Initialize-MineComePlayAudio {
 if(!$IsWindows -or ('MineCome.Probes.PlayAudio' -as [type])){return}
 try{Add-Type -Path (Join-Path $PSScriptRoot 'PlayMineComeAudio.cs') -ErrorAction Stop}
 catch{return}
}
function Start-MineComePlayAudio([int]$ProducerPid,[long]$ProducerStart,[string]$JavaHome){
 if(!('MineCome.Probes.PlayAudio' -as [type])){return}
 try{
  $exe=Join-Path $JavaHome 'bin/java.exe'
  return [MineCome.Probes.PlayAudio]::InspectAsync($ProducerPid,$ProducerStart,$exe)
 }catch{return}
}
function Get-MineComePlayAudioMessage($Reading){
 if(!$Reading -or $Reading.Muted -isnot [bool] -or $null -eq $Reading.Volume){return}
 $volume=[double]$Reading.Volume
 if(![double]::IsFinite($volume) -or $volume -lt 0 -or $volume -gt 1 -or (!$Reading.Muted -and $volume -gt 0)){return}
 $state=if(!$Reading.Muted){'at zero volume'}elseif($volume -gt 0){'muted'}else{'muted and at zero volume'}
 $fix=if(!$Reading.Muted){'raise its volume'}elseif($volume -gt 0){'unmute it'}else{'unmute it and raise its volume'}
 $name=([string]$Reading.Device -replace '[\p{C}\p{Zl}\p{Zp}]',' ').Trim()
 $where=if($name -and $name.Length -le 128){" on $name"}else{''}
 "Minecraft sound is $state in the Windows mixer$where. While Play is running, open Settings > System > Sound > Volume mixer, find Java under Apps, and $fix."
}
function Show-MineComePlayAudioWarning($Check){
 try{
  if(!$Check -or !$Check.IsCompletedSuccessfully){return}
  $message=Get-MineComePlayAudioMessage $Check.Result
  if($message){Write-Host $message -ForegroundColor Yellow}
 }catch{return}
}
