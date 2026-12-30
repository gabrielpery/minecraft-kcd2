#requires -Version 7.0
# SPDX-License-Identifier: GPL-3.0-or-later
# Direct, bounded HTTP for the official tools' numeric loopback endpoint only.
function Invoke-MineComeToolsRequest {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory=$true)][string]$PathAndQuery,
        [ValidateRange(1,65535)][int]$Port = 1403,
        [ValidateRange(1,30000)][int]$TimeoutMilliseconds = 3000,
        [ValidateRange(1,1048576)][int]$MaximumResponseBytes = 1048576,
        [scriptblock]$AfterDispatch,
        $GameplayConnection
    )
    if ($PathAndQuery -notmatch '^/api(?:/|\?)' -or $PathAndQuery -match '[\r\n]') {
        throw 'Only a relative official-tools /api request is allowed'
    }
    $uri = [Uri]::new("http://127.0.0.1:$Port$PathAndQuery", [UriKind]::Absolute)
    if ($uri.Scheme -ne 'http' -or $uri.Host -ne '127.0.0.1' -or $uri.Port -ne $Port -or $uri.UserInfo -or $uri.Fragment) {
        throw 'Request must target the fixed 127.0.0.1 HTTP endpoint'
    }
    $reusable = $false
    if ($null -ne $GameplayConnection) {
        if ($GameplayConnection -isnot [MineCome.Probes.GameplayToolsConnection]) { throw 'Expected a gameplay tools connection' }
        $client = $GameplayConnection.Begin($Port)
    } else {
        $handler = [Net.Http.HttpClientHandler]::new()
        $handler.UseProxy = $false
        $handler.AllowAutoRedirect = $false
        $handler.UseCookies = $false
        $client = [Net.Http.HttpClient]::new($handler)
        $client.Timeout = [Threading.Timeout]::InfiniteTimeSpan
    }
    if ($GameplayConnection) { $deadline = [Environment]::TickCount64 + $TimeoutMilliseconds }
    $cancellation = [Threading.CancellationTokenSource]::new($TimeoutMilliseconds)
    $request = [Net.Http.HttpRequestMessage]::new([Net.Http.HttpMethod]::Get, $uri)
    $response = $null
    $stream = $null
    $output = [IO.MemoryStream]::new()
    $dispatchFailure = $null
    try {
        $pending = $client.SendAsync($request, [Net.Http.HttpCompletionOption]::ResponseHeadersRead, $cancellation.Token)
        # Optional local work stays on the caller's runspace, inside the
        # original timeout. Observe and dispose the response even if it fails.
        try {
            if ($AfterDispatch) { $null = & $AfterDispatch $pending }
        } catch {
            $dispatchFailure = $_
            throw
        } finally {
            if ($GameplayConnection -and !$pending.IsCompleted) {
                $response = $GameplayConnection.AwaitHeaders($pending, $cancellation, $deadline)
            } else { $response = $pending.GetAwaiter().GetResult() }
        }
        $status = [int]$response.StatusCode
        if ($status -ne 200) { throw "Official tools returned HTTP $status; redirects are disabled" }
        if ($null -ne $response.Content.Headers.ContentLength -and $response.Content.Headers.ContentLength -gt $MaximumResponseBytes) {
            throw 'Official tools response exceeded the bounded diagnostic size'
        }
        $contentStream = $response.Content.ReadAsStreamAsync($cancellation.Token)
        if ($GameplayConnection -and !$contentStream.IsCompleted) {
            $stream = $GameplayConnection.AwaitStream($contentStream, $cancellation, $deadline)
        } else { $stream = $contentStream.GetAwaiter().GetResult() }
        $buffer = [byte[]]::new(8192)
        while ($true) {
            $allowed = [Math]::Min($buffer.Length, $MaximumResponseBytes - [int]$output.Length + 1)
            $read = $stream.ReadAsync($buffer, 0, $allowed, $cancellation.Token)
            if ($GameplayConnection -and !$read.IsCompleted) {
                $received = $GameplayConnection.AwaitRead($read, $cancellation, $deadline)
            } else { $received = $read.GetAwaiter().GetResult() }
            if ($received -eq 0) { break }
            if ($output.Length + $received -gt $MaximumResponseBytes) { throw 'Official tools response exceeded the bounded diagnostic size' }
            $output.Write($buffer, 0, $received)
        }
        $reusable = $response.Version -eq [Version]'1.1' -and !$response.Headers.ConnectionClose
        [pscustomobject]@{ StatusCode = $status; Body = [Text.Encoding]::UTF8.GetString($output.ToArray()) }
    }
    catch {
        # GetResult in finally can throw a second exception. Preserve the
        # local failure even when the pending HTTP response timed out too.
        if ($dispatchFailure) { throw $dispatchFailure }
        if ($cancellation.IsCancellationRequested) {
            $message = 'Official tools request exceeded its absolute timeout'
            # Only a cancelled transport on a direct gameplay request is
            # eligible for independent receipt checks. A failed callback,
            # response size violation or HTTP error is never a camera timeout.
            if ($GameplayConnection -and (!$response -or [int]$response.StatusCode -eq 200)) {
                $cause = $_.Exception
                while ($cause -and $cause -isnot [OperationCanceledException]) { $cause = $cause.InnerException }
                if ($cause) { throw [TimeoutException]::new($message,$cause) }
            }
            throw $message
        }
        throw
    }
    finally {
        if ($stream) { $stream.Dispose() }
        if ($response) { $response.Dispose() }
        $request.Dispose()
        $output.Dispose()
        if ($null -ne $GameplayConnection) { $GameplayConnection.End($reusable) }
        else { $client.Dispose() }
        $cancellation.Dispose()
    }
}

function Get-MineComeToolsConsoleBinding {
    param([ValidateRange(1,65535)][int]$Port = 1403)
    $binding = Invoke-MineComeToolsRequest -PathAndQuery '/api/System/Console?info' -Port $Port
    if ($binding.Body -notmatch '(?<![A-Za-z0-9_])ExecuteString(?![A-Za-z0-9_])') {
        throw 'Official tools Console ExecuteString binding is not ready'
    }
    $binding
}
