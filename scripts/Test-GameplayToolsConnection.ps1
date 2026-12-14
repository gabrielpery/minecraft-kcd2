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
    if((Send-TestCommand one).Body -cne 'ok' -or (Send-TestCommand two).Body -cne 'ok' -or $connection.Connections -ne 1){throw 'Connection was not reused.'}
    $failed=$false
    try{Send-TestCommand drop}catch{$failed=$true}
    if(!$failed){throw 'Unexpected response to dropped command.'}
    if((Send-TestCommand close).Body -cne 'ok'){throw 'Explicit cleanup request failed.'}
    $failed=$false
    try{Send-TestCommand redirect}catch{$failed=$_.Exception.Message -match 'HTTP 302'}
    if(!$failed){throw 'Redirect not rejected.'}
    if((Send-TestCommand end).Body -cne 'ok'){throw 'Last independent request failed.'}
    if(!(Wait-Job $job -Timeout 3)){throw 'Fixture did not finish.'}
    Receive-Job $job
    if(($received.ToArray() -join ',') -cne 'one,two,drop,close,redirect,end' -or $connection.Connections -ne 4){
        throw 'A command was repeated, reordered or missed.'
    }
    'PASS gameplay HTTP reuse, lost response without replay, peer close, redirect rejection and cleanup'
}finally{
    $connection.Dispose()
    $listener.Stop()
    Remove-Job $job -Force
}
