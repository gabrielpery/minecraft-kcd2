#Requires -Version 7.3
# Optional read-only witness for Test-GameplayBuildCapacity. Sample one
# adaptive Minecraft layer per cardinal direction, never the desktop.
function New-GameplayCapacityReader($Ready,[string]$Directory){
    $run=$Ready.run
    if($run -cnotmatch '^[a-f0-9]{32}$' -or $Ready.target_pid -ne $PID -or
       $Ready.mapping_name -cne "Local\MineComeHud_$run" -or $Ready.mutex_name -cne "Local\MineComeHudLock_$run"){
        throw 'Unexpected capacity mapping identity.'
    }
    $bytes=[byte[]]::new(256+1280*720*12)
    # Commit the destination pages before competing with the publisher.
    [Array]::Clear($bytes,0,$bytes.Length)
    $map=$lock=$reader=$null
    try{
        $map=[IO.MemoryMappedFiles.MemoryMappedFile]::OpenExisting($Ready.mapping_name,[IO.MemoryMappedFiles.MemoryMappedFileRights]::Read)
        $reader=$map.CreateViewStream(0,$bytes.Length,[IO.MemoryMappedFiles.MemoryMappedFileAccess]::Read)
        $lock=[Threading.Mutex]::OpenExisting($Ready.mutex_name)
        [pscustomobject]@{Map=$map;Lock=$lock;Reader=$reader;Buffer=$bytes;Ready=$Ready;Directory=$Directory;Captured=@{};Sequence=0L}
    }catch{
        foreach($item in $lock,$reader,$map){if($null -ne $item){$item.Dispose()}}
        throw
    }
}

function Read-GameplayCapacityBytes($Witness,[int]$Length){
    $reader=$Witness.Reader
    $bytes=$Witness.Buffer
    $lock=$Witness.Lock
    $reader.Position=0
    try{if(!$lock.WaitOne(0)){return $false}}
    catch [Threading.AbandonedMutexException]{$lock.ReleaseMutex();throw}
    try{$reader.ReadExactly($bytes,0,$Length)}finally{$lock.ReleaseMutex()}
    return $true
}

function Save-GameplayCapacityFrame($Witness){
    if($Witness.Captured.Count -eq 4){return}
    $bytes=$Witness.Buffer
    $ready=$Witness.Ready
    # Keep all PowerShell field checks and disk I/O outside the mutex.
    # Re-read the complete record under one lock, discarding a raced probe.
    if(!(Read-GameplayCapacityBytes $Witness 256)){return}
    if([BitConverter]::ToUInt32($bytes,188) -ne 0x3256434d -or [BitConverter]::ToUInt32($bytes,116) -ne 1){return}
    $x=[BitConverter]::ToSingle($bytes,148)
    $y=[BitConverter]::ToSingle($bytes,152)
    $yaw=[Math]::Atan2($y,$x)*2/[Math]::PI
    if(![double]::IsFinite($yaw) -or [Math]::Abs($yaw-[Math]::Round($yaw)) -gt .25){return}
    $index=([int][Math]::Round($yaw)+4)%4
    if($Witness.Captured.ContainsKey($index)){return}
    $probe=[BitConverter]::ToInt64($bytes,80)
    if(!(Read-GameplayCapacityBytes $Witness $bytes.Length) -or
       [BitConverter]::ToInt64($bytes,80) -ne $probe -or [BitConverter]::ToUInt32($bytes,116) -ne 1){return}
    $now=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    if([Text.Encoding]::ASCII.GetString($bytes,0,8) -cne 'MCHUDS03' -or
       [Text.Encoding]::ASCII.GetString($bytes,16,32) -cne $ready.run){throw 'Unrecognized capacity frame.'}
    $fields=@{8=3;12=256;48=$ready.producer_pid;52=$PID;96=1280;100=720;104=5120;108=(1280*720*12);112=2;184=1;188=0x3256434d;192=0x3150434d}
    foreach($pair in $fields.GetEnumerator()){
        if([BitConverter]::ToUInt32($bytes,$pair.Key) -ne $pair.Value){throw "Capacity header differs at $($pair.Key)."}
    }
    $seq=[BitConverter]::ToInt64($bytes,80)
    $utc=[BitConverter]::ToInt64($bytes,88)
    $camera=[BitConverter]::ToInt64($bytes,128)
    if([BitConverter]::ToInt64($bytes,56) -ne [long]$ready.producer_start_filetime -or
       [BitConverter]::ToInt64($bytes,64) -ne [long]$ready.target_start_filetime -or
       [BitConverter]::ToInt64($bytes,72) -ne $ready.expires_utc_ms -or
       $now -ge $ready.expires_utc_ms -or $seq -le $Witness.Sequence -or
       [Math]::Abs($utc-$now) -gt 250 -or $camera -gt $utc+50 -or $camera -lt $utc-1000){
        throw 'Stale or foreign capacity frame.'
    }
    $file=[IO.File]::Open((Join-Path $Witness.Directory "turn-capacity-$index.bin"),[IO.FileMode]::CreateNew,[IO.FileAccess]::Write)
    try{$file.Write($bytes,0,$bytes.Length)}finally{$file.Dispose()}
    $Witness.Sequence=$seq
    $Witness.Captured[$index]=$seq
}
