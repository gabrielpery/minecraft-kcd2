#requires -Version 7.0
# SPDX-License-Identifier: GPL-3.0-or-later
# Shared gate and bounded log/HTTP helpers for explicitly invoked original probes.
if(-not ('MineCome.Probes.TcpOwner' -as [type])) {
    # Public Windows IP Helper ABI, not a game offset/hook. Enumerating only
    # IPv4 listeners keeps per-pose ownership checks within the frame lease.
    # https://learn.microsoft.com/windows/win32/api/iphlpapi/nf-iphlpapi-getextendedtcptable
    # https://learn.microsoft.com/windows/win32/api/tcpmib/ns-tcpmib-mib_tcprow_owner_pid
    # https://learn.microsoft.com/windows/win32/api/iprtrmib/ne-iprtrmib-tcp_table_class
    # https://learn.microsoft.com/windows/win32/api/winbase/nf-winbase-queryfullprocessimagenamew
    # https://learn.microsoft.com/windows/win32/api/processthreadsapi/nf-processthreadsapi-getprocesstimes
    Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using Microsoft.Win32.SafeHandles;
namespace MineCome.Probes {
 public static class CameraGeometry {
  // Each wire box contains six signed 16-bit coordinates in sixteenths
  // of a block. Decode without allocating a string per coordinate.
  public static bool ValidBoxes(string packed) {
   if(packed==null || packed.Length>512*24 || packed.Length%24!=0)return false;
   Span<int> low=stackalloc int[3];
   for(int i=0;i<packed.Length;i+=24) {
    for(int j=0;j<6;j++) {
     int value=0;
     for(int n=0;n<4;n++){
      char c=packed[i+j*4+n];
      int digit=c>='0'&&c<='9'?c-'0':c>='a'&&c<='f'?c-'a'+10:-1;
      if(digit<0)return false;
      value=(value<<4)|digit;
     }
     if(value>=32768)value-=65536;
     if(j<3)low[j]=value;
     else if(value<=low[j-3] || value-low[j-3]>32)return false;
    }
   }
   return true;
  }
 }
 // This is only a hint to parse a reply early. The single caller always
 // checks the run and sequence and awaits the entire HTTP exchange.
 public sealed class ViewReplySignal : IDisposable {
  readonly FileSystemWatcher watcher;
  readonly System.Threading.AutoResetEvent arrival;
  public System.Threading.WaitHandle Arrival => arrival;
  volatile TaskCompletionSource<bool> signal;
  public ViewReplySignal(string path) {
   watcher=new FileSystemWatcher(Path.GetDirectoryName(path),Path.GetFileName(path));
   arrival=new System.Threading.AutoResetEvent(false);
   try {
    watcher.NotifyFilter=NotifyFilters.LastWrite | NotifyFilters.FileName;
    watcher.Changed+=Wake;
    watcher.Created+=Wake;
    watcher.EnableRaisingEvents=true;
   } catch { watcher.Dispose(); arrival.Dispose(); throw; }
  }
  void Wake(object sender,FileSystemEventArgs args) {
   signal?.TrySetResult(true);
   // A timer reply or a stride can wake the same worker after HTTP.
   // FileSystemWatcher may already have queued a callback at shutdown.
   try { arrival.Set(); } catch(ObjectDisposedException) {}
  }
  public void Arm() {
   arrival.Reset();
   signal=new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
  }
  public bool Arrived(Task response) {
   // Wait for either signal, at most one camera interval. No polling,
   // no extra wait after HTTP and no open handle to the game's file.
   return response!=null && !response.IsCompleted &&
     Task.WaitAny(new Task[]{signal.Task,response},20)==0;
  }
  // A camera may be sampled from the next game timer, after the HTTP
  // response. Wait for that file once per notification. A coalesced or
  // missed wake falls through to the same bounded read/validation loop.
  public bool WaitAfterResponse(int milliseconds) {
   var pending=signal;
   if(pending==null)return false;
   if(pending.Task.Wait(milliseconds))signal=null;
   return true;
  }
  public void Dispose() { watcher.Dispose(); arrival.Dispose(); }
 }
 public static class TcpOwner {
  const uint ProcessQueryLimitedInformation=0x1000;
  [DllImport("kernel32.dll",SetLastError=true)]
  static extern SafeProcessHandle OpenProcess(uint access,bool inherit,int pid);
  [DllImport("kernel32.dll",SetLastError=true,CharSet=CharSet.Unicode,ExactSpelling=true)]
  static extern bool QueryFullProcessImageNameW(SafeProcessHandle process,uint flags,[Out] char[] path,ref int length);
  [DllImport("kernel32.dll",SetLastError=true)]
  static extern bool GetProcessTimes(SafeProcessHandle process,out long created,out long exited,out long kernel,out long user);
  public static void AssertOwner(int port,int pid,string path,DateTime startedUtc) {
   // One fresh handle per dispatch. Keep the PID pinned across both
   // identity queries and the listener snapshot. Never cache a match.
   if(pid<=0 || string.IsNullOrEmpty(path) || path.Length>=32768 || startedUtc.Kind!=DateTimeKind.Utc)
    throw new InvalidOperationException("Invalid captured tools process identity.");
   using(var process=OpenProcess(ProcessQueryLimitedInformation,false,pid)) {
    if(process.IsInvalid) throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
    int length=Math.Max(512,path.Length+1);
    char[] image=new char[length];
    if(!QueryFullProcessImageNameW(process,0,image,ref length) ||
       !GetProcessTimes(process,out long created,out _,out _,out _))
     throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
    if(length!=path.Length || !path.AsSpan().Equals(image.AsSpan(0,length),StringComparison.OrdinalIgnoreCase) ||
       created!=startedUtc.ToFileTimeUtc()) throw new InvalidOperationException("Captured tools process identity changed.");
    if(!OwnsLoopback(port,pid))
     throw new InvalidOperationException("The captured tools process does not own the numeric loopback endpoint; no request sent.");
   }
  }
  const int TcpTableOwnerPidListener=3; // The API returns only listening endpoints.
  [DllImport("iphlpapi.dll", SetLastError=false)]
  static extern uint GetExtendedTcpTable(IntPtr table,ref int size,bool order,int family,int tableClass,uint reserved);
  public static bool OwnsLoopback(int port,int expectedPid) {
   // Most tables fit in this first read. A larger table gets the same
   // three bounded retries as after the former size-only query.
   int size=4096;
   for(int attempt=0;attempt<4;attempt++) {
    int capacity=size;IntPtr buffer=Marshal.AllocHGlobal(capacity);
    try {
     uint result=GetExtendedTcpTable(buffer,ref size,false,2,TcpTableOwnerPidListener,0);
     if(result==122) {if(size<4 || size>1048576) throw new InvalidOperationException("Listener table bound exceeded");continue;}
     if(result!=0 || size<4 || size>capacity) throw new InvalidOperationException("IPv4 listener table read failed");
     int count=Marshal.ReadInt32(buffer);if(count<0 || count>(size-4)/24) throw new InvalidOperationException("Malformed listener table");
     int matches=0;bool owned=false;
     for(int i=0;i<count;i++) {
      IntPtr row=IntPtr.Add(buffer,4+i*24);uint localPort=unchecked((uint)Marshal.ReadInt32(row,8));
      int decoded=(int)(((localPort&255)<<8)|((localPort>>8)&255));if(decoded!=port)continue;
      matches++;
      // This host has reported dwState=1 for a working HTTP listener in this
      // listener-only table. Use the documented table class for listener status;
      // exact loopback address, port uniqueness and PID ownership remain required.
      owned=unchecked((uint)Marshal.ReadInt32(row,4))==0x0100007fU && Marshal.ReadInt32(row,20)==expectedPid;
     }
     return matches==1 && owned;
    } finally {Marshal.FreeHGlobal(buffer);}
   }
   throw new InvalidOperationException("Listener table kept changing");
  }
 }
}
'@
}
function Get-MineComeProbeContext {
    $root=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
    $inventory=Get-Content -LiteralPath (Join-Path $root 'runtime/environment.json') -Raw | ConvertFrom-Json
    $tools=@($inventory.steam.relevant_apps | Where-Object { $_.role -eq 'official_tools' -and $_.installed })
    if($tools.Count -ne 1 -or $tools[0].distribution -ne 'Steam' -or $tools[0].app_id -ne '2429020') { throw 'One discovered official Steam tools installation is required.' }
    $gameRoot=(Resolve-Path -LiteralPath $tools[0].install_path).Path
    $exe=(Resolve-Path -LiteralPath (Join-Path $gameRoot 'Bin/Win64ReleaseSteamLTO_DLL/KingdomCome.exe')).Path
    $pinned=@($tools[0].binaries | Where-Object { $_.path -eq $exe })
    $version=(Get-Item -LiteralPath $exe).VersionInfo
    $hash=(Get-FileHash -LiteralPath $exe).Hash
    if($pinned.Count -ne 1 -or $pinned[0].sha256 -ne $hash -or $version.FileVersion -ne '1.5.5.0' -or $version.ProductVersion -ne '1.5.5.0' -or
        $version.FileMajorPart -ne 1 -or $version.FileMinorPart -ne 0 -or $version.FileBuildPart -ne 0 -or $version.FilePrivatePart -ne 0) { throw 'The exact pinned fixed1.0.0.0/display1.5.5.0 tools executable is required.' }
    $games=@(Get-Process KingdomCome -ErrorAction SilentlyContinue | Where-Object { $_.Path -eq $exe })
    if($games.Count -ne 1) { throw 'An already-running official tools test world is required; no game is launched by this probe.' }
    $context=[pscustomobject]@{ProjectRoot=$root;GameRoot=$gameRoot;GamePath=$exe;GameHash=$hash;GamePid=$games[0].Id;GameStartedUtc=$games[0].StartTime.ToUniversalTime();GameLog=(Join-Path $gameRoot 'kcd.log')}
    Assert-MineComeProbeContext $context
    if(-not (Test-Path -LiteralPath $context.GameLog)) { throw 'Current tools game log is missing.' }
    $context
}
function Assert-MineComeProbeContext($Context) {
    try{[MineCome.Probes.TcpOwner]::AssertOwner(1403,$Context.GamePid,$Context.GamePath,$Context.GameStartedUtc)}
    catch{throw $_.Exception.GetBaseException()}
}
function Invoke-MineComeProbeConsole($Context,[string]$Command) {
    Assert-MineComeProbeContext $Context
    Invoke-MineComeToolsRequest -PathAndQuery ('/api/System/Console/ExecuteString?command='+[Uri]::EscapeDataString($Command)) | Out-Null
}
function Read-MineComeProbeLog($Context,[long]$Offset) {
    $stream=[IO.FileStream]::new($Context.GameLog,[IO.FileMode]::Open,[IO.FileAccess]::Read,([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
    try {
        $length=$stream.Length
        if($length -lt $Offset -or $length-$Offset -gt 8388608) { throw 'Log changed or exceeded the bounded8MiB probe extent.' }
        $stream.Position=$Offset;$bytes=[byte[]]::new([int]($length-$Offset));$read=0
        while($read -lt $bytes.Length) {
            $received=$stream.Read($bytes,$read,$bytes.Length-$read)
            if($received -eq 0) { throw 'The game log was truncated during capture.' }
            $read+=$received
        }
        [Text.Encoding]::UTF8.GetString($bytes)
    } finally { $stream.Dispose() }
}
function New-MineComeProbeRun($Context,[string]$Prefix,[string]$Module,[string]$EntryPoint,[switch]$PrepareOnly) {
    if($Prefix -notmatch '^[a-z-]{1,40}$' -or $EntryPoint -notmatch '^[A-Za-z][A-Za-z0-9_]{1,60}$') { throw 'Invalid internal probe identifier.' }
    $run=[Guid]::NewGuid().ToString('N')
    $directory=Join-Path $Context.ProjectRoot ('runtime/evidence/'+$Prefix+'-'+(Get-Date -Format 'yyyyMMdd-HHmmss')+'-'+$run)
    New-Item -ItemType Directory -Path $directory | Out-Null
    $source=(Resolve-Path -LiteralPath $Module).Path;$sourceHash=(Get-FileHash -LiteralPath $source).Hash
    $snapshot=Join-Path $directory ([IO.Path]::GetFileName($source))
    Copy-Item -LiteralPath $source -Destination $snapshot
    $snapshotHash=(Get-FileHash -LiteralPath $snapshot).Hash
    if($sourceHash -ne $snapshotHash) { throw 'Probe source changed while copying; no module load attempted.' }
    (Get-Item -LiteralPath $snapshot).IsReadOnly=$true
    $offset=(Get-Item -LiteralPath $Context.GameLog).Length
    $probe=[pscustomobject]@{Run=$run;Directory=$directory;Source=$source;SourceHash=$sourceHash;Snapshot=$snapshot;SnapshotHash=$snapshotHash;Offset=$offset;EntryPoint=$EntryPoint;FunctionReloadVerified=$false;
        PreparedGamePid=$Context.GamePid;PreparedGameStartFileTime=$Context.GameStartedUtc.ToFileTimeUtc()}
    if(-not $PrepareOnly){Initialize-MineComeProbeRun $Context $probe}
    $probe
}
function Initialize-MineComeProbeRun($Context,$Probe) {
    # Split preparation from dispatch so callers can retain exact failure evidence.
    # A timed-out module load is never automatically repeated.
    if($Probe.Run -cnotmatch '^[0-9a-f]{32}$' -or $Probe.EntryPoint -cnotmatch '^[A-Za-z][A-Za-z0-9_]{1,60}$' -or
        $Probe.FunctionReloadVerified -ne $false -or $Probe.PSObject.Properties.Name -contains 'LoadAttempted') {throw 'Probe load may only be attempted once.'}
    if((Get-FileHash -LiteralPath $Probe.Snapshot).Hash -cne $Probe.SnapshotHash){throw 'Prepared probe snapshot changed before dispatch.'}
    if($Context.GamePid -ne $Probe.PreparedGamePid -or $Context.GameStartedUtc.ToFileTimeUtc() -ne $Probe.PreparedGameStartFileTime){throw 'Prepared probe target process changed.'}
    Assert-MineComeProbeContext $Context
    $Probe | Add-Member NoteProperty LoadAttempted $true
    $run=$Probe.Run;$EntryPoint=$Probe.EntryPoint;$offset=$Probe.Offset
    $path=$Probe.Snapshot.Replace('\','/').Replace("'","\'")
    Invoke-MineComeProbeConsole $Context ("#local old=MineCome and MineCome.$EntryPoint; Script.LoadScript('$path'); local ok=MineCome and type(MineCome.$EntryPoint)=='function' and MineCome.$EntryPoint~=old; System.LogAlways('[MineComeProbeContract] $run '..tostring(not not ok))")
    Invoke-MineComeProbeConsole $Context ("#System.LogAlways('[MineComeProbeFlush] $run')")
    $deadline=[DateTime]::UtcNow.AddSeconds(4);$verified=$false
    do {
        $fresh=Read-MineComeProbeLog $Context $offset
        if($fresh -match ('\[MineComeProbeContract\] '+$run+' false')) { throw 'Unique source snapshot failed function-reference verification.' }
        $verified=$fresh -match ('\[MineComeProbeContract\] '+$run+' true\r?\n')
        if($verified){break};Start-Sleep -Milliseconds 50
    } while([DateTime]::UtcNow -lt $deadline)
    if(-not $verified) { throw 'No fresh engine source-evaluation contract receipt.' }
    $Probe.FunctionReloadVerified=$true
}
function Get-MineComeProbeReceipts([string]$Log,[string]$Tag,[string]$Run) {
    if($Tag -notmatch '^[A-Za-z][A-Za-z0-9]{1,60}$' -or $Run -notmatch '^[0-9a-f]{32}$') { throw 'Invalid internal receipt identifier.' }
    foreach($match in [regex]::Matches($Log,('\['+$Tag+'\] (\{[^\r\n]*\})\r?\n'))) {
        $receipt=$match.Groups[1].Value | ConvertFrom-Json
        if($receipt.schema -eq 1 -and $receipt.run -eq $Run) { $receipt }
    }
}
. (Join-Path $PSScriptRoot '../kcd2/tools-http.ps1')
