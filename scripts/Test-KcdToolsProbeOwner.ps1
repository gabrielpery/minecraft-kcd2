#Requires -Version 7.0
# SPDX-License-Identifier: GPL-3.0-or-later
# Only this process and a temporary loopback listener. No client connects.
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'KcdToolsProbeHelpers.ps1')
function Require-Rejection([scriptblock]$Check){
    try{& $Check}catch [InvalidOperationException]{return}
    throw 'Unexpectedly accepted mismatched process or listener.'
}
$self=[Diagnostics.Process]::GetCurrentProcess()
$listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
try{
    $path=$self.MainModule.FileName;$started=$self.StartTime.ToUniversalTime()
    $listener.Start()
    $port=$listener.LocalEndpoint.Port
    [MineCome.Probes.TcpOwner]::AssertOwner($port,$PID,$path,$started)
    [MineCome.Probes.TcpOwner]::AssertOwner($port,$PID,$path.ToUpperInvariant(),$started)
    Require-Rejection {[MineCome.Probes.TcpOwner]::AssertOwner($port,$PID,($path.Substring(0,$path.Length-1)+'!'),$started)}
    Require-Rejection {[MineCome.Probes.TcpOwner]::AssertOwner($port,$PID,$path,$started.AddTicks(1))}
    Require-Rejection {[MineCome.Probes.TcpOwner]::AssertOwner($port,0,$path,$started)}
    if([MineCome.Probes.TcpOwner]::OwnsLoopback($port,$PID+1)){throw 'Wrong listener owner accepted.'}
    $listener.Stop()
    Require-Rejection {[MineCome.Probes.TcpOwner]::AssertOwner($port,$PID,$path,$started)}
    'PASS process path, creation FILETIME, PID and temporary loopback ownership'
}finally{$listener.Stop();$self.Dispose()}
