#Requires -Version 7.3
# SPDX-License-Identifier: GPL-3.0-or-later
# Local HTTP fixture only. Never connects to the game.
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayMovementHost.ps1')
$listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
$listener.Start()
$port=$listener.LocalEndpoint.Port
$received=[Collections.Concurrent.ConcurrentQueue[string]]::new()
$connection=[MineCome.Probes.GameplayToolsConnection]::new()
$job=Start-ThreadJob -ArgumentList $listener,$received -ScriptBlock {
    param($Listener,$Received)
    $ErrorActionPreference='Stop'
    while($true){
        $peer=$Listener.AcceptTcpClient()
        try{
            $stream=$peer.GetStream()
            $reader=[IO.StreamReader]::new($stream,[Text.Encoding]::ASCII)
            while($line=$reader.ReadLine()){
                while($reader.ReadLine()){}
                $name=$line.Split(' ')[1].Substring(5)
                $Received.Enqueue($name)
                # Lose the response after processing this command. A retry
                # would arrive on a second connection with the same name.
                if($name -eq 'drop'){break}
                if($name -in @('delay','callback-delay')){[Threading.Thread]::Sleep(400);break}
                $status=if($name -eq 'redirect'){'302 Found'}else{'200 OK'}
                $headers=if($name -eq 'close'){"Connection: close`r`n"}else{''}
                $bytes=[Text.Encoding]::ASCII.GetBytes("HTTP/1.1 $status`r`n${headers}Content-Length: 2`r`n`r`nok")
                $stream.Write($bytes)
                if($name -eq 'close'){break}
                if($name -eq 'end'){return}
            }
        }finally{$peer.Dispose()}
    }
}
function Send-TestCommand([string]$Name){
    Invoke-MineComeToolsRequest -PathAndQuery "/api/$Name" -Port $port -GameplayConnection $connection -TimeoutMilliseconds 2500
}
try{
    # Model a delayed cancellation timer. The connection owner must not
    # wait for a scheduler callback or consume a response after expiry.
    foreach($part in 'Headers','Stream','Read'){
        $cancel=[Threading.CancellationTokenSource]::new(5000)
        $time=[Diagnostics.Stopwatch]::StartNew()
        $pending=switch($part){
            'Headers' {[Threading.Tasks.TaskCompletionSource[Net.Http.HttpResponseMessage]]::new()}
            'Stream'  {[Threading.Tasks.TaskCompletionSource[IO.Stream]]::new()}
            'Read'    {[Threading.Tasks.TaskCompletionSource[int]]::new()}
        }
        $method='Await'+$part
        $expired=$false
        try{$null=$connection.$method($pending.Task,$cancel,([Environment]::TickCount64+12))}
        catch [OperationCanceledException]{$expired=$cancel.IsCancellationRequested}
        finally{$cancel.Dispose()}
        if(!$expired -or $time.ElapsedMilliseconds -ge 1000){throw "IO deadline relied on delayed cancellation for $part."}
        if($part -eq 'Headers'){
            $late=[Net.Http.HttpResponseMessage]::new()
            $late.Content=[Net.Http.StringContent]::new('late')
            $pending.SetResult($late)
            $closed=$false
            try{$null=$late.Content.ReadAsStringAsync().GetAwaiter().GetResult()}catch [ObjectDisposedException]{$closed=$true}
            if(!$closed){throw 'Late headers were left readable.'}
        }elseif($part -eq 'Stream'){
            $late=[IO.MemoryStream]::new()
            $pending.SetResult($late)
            if($late.CanRead){throw 'Late body was left readable.'}
        }else{$pending.SetResult(2)}
    }
    if((Send-TestCommand one).Body -cne 'ok' -or (Send-TestCommand two).Body -cne 'ok' -or $connection.Connections -ne 1){throw 'Connection was not reused.'}
    $failed=$false
    try{Send-TestCommand drop}catch{$failed=$true}
    if(!$failed){throw 'Unexpected response to dropped command.'}
    if((Send-TestCommand close).Body -cne 'ok'){throw 'Explicit cleanup request failed.'}
    $failed=$false
    try{Send-TestCommand redirect}catch{$failed=$_.Exception.Message -match 'HTTP 302'}
    if(!$failed){throw 'Redirect not rejected.'}
    $timeout=$false
    try{Invoke-MineComeToolsRequest -PathAndQuery '/api/delay' -Port $port -GameplayConnection $connection -TimeoutMilliseconds 150}
    catch [TimeoutException]{
        $timeout=$_.Exception.InnerException -is [OperationCanceledException] -and
            $_.Exception.Message -ceq 'Official tools request exceeded its absolute timeout'
    }
    if(!$timeout){throw 'Expected a distinct cancellation for an actual transport timeout.'}
    if((Send-TestCommand ready).Body -cne 'ok'){throw 'Failed to reconnect after timeout.'}
    # Losing the response must not hide a local failure or make it eligible
    # for camera timeout recovery. Observe cancellation before returning.
    $callback=@{Pending=$null};$failed=$false
    try{
        Invoke-MineComeToolsRequest -PathAndQuery '/api/callback-delay' -Port $port -GameplayConnection $connection -TimeoutMilliseconds 150 -AfterDispatch {
            param($responseTask)
            $callback.Pending=$responseTask
            throw [IO.IOException]::new('camera staging failed')
        }
    }catch [IO.IOException]{$failed=$_.Exception.Message -ceq 'camera staging failed'}
    if(!$failed -or !$callback.Pending -or !$callback.Pending.IsCanceled){throw 'Camera callback failure lost during transport cancellation.'}
    if((Send-TestCommand end).Body -cne 'ok'){throw 'Last independent request failed.'}
    if(!(Wait-Job $job -Timeout 3)){throw 'Fixture did not finish.'}
    Receive-Job $job
    if(($received.ToArray() -join ',') -cne 'one,two,drop,close,redirect,delay,ready,callback-delay,end' -or $connection.Connections -ne 6){
        throw 'A command was repeated, reordered or missed.'
    }
    'PASS gameplay HTTP reuse, lost response without replay, peer close, redirect rejection, timeout, callback failure and cleanup'
}finally{
    $connection.Dispose()
    $listener.Stop()
    Remove-Job $job -Force
}
