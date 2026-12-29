#Requires -Version 7.3
# Read-only launcher checks. Requires the same installation as Play preflight.
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'powershell7.ps1')
$root=Split-Path -Parent $PSScriptRoot
$play=Join-Path $root 'runtime/gameplay/play/instance'
$survival=Join-Path $root 'runtime/gameplay/survival/instance'
$isolated=Join-Path $root ('runtime/evidence/survival preflight '+[guid]::NewGuid().ToString('N')+'/instance')
$entry=Join-Path $PSScriptRoot 'Play-MineCome.ps1'
function Assert-SurvivalPlan([hashtable]$Options,[string]$Expected,[bool]$Start){
    $output=@(& $entry -PreflightOnly @Options)
    $plan=$output[0]
    if($output[-1] -cne 'MINECOME_PLAY_PREFLIGHT_PASS no_changes=true' -or $plan.kind -cne 'minecome_play_preflight_v1' -or
       $plan.instance -ine $Expected -or $plan.survival_start -isnot [bool] -or $plan.survival_start -ne $Start -or
       $plan.scenery_collision -isnot [bool] -or $plan.scenery_collision -eq [bool]$Options['NoSceneryCollision'] -or
       !$plan.automatic_activation -or !$plan.combat -or !$plan.explore -or !$plan.hide_native_vitals -or
       $plan.files_changed -or $plan.game_launched){throw 'Unexpected MineCome launch plan.'}
}
foreach($value in $true,$false){
    $arguments=Get-MineComePowerShell7Arguments $entry @{Survival=[switch]$value;PreflightOnly=$true}
    if($arguments -cnotcontains ('-Survival:$'+$value.ToString().ToLowerInvariant()) -or $arguments -cnotcontains '-PreflightOnly:$true'){
        throw 'Windows PowerShell did not forward the requested startup switches.'
    }
}
foreach($path in @($play,$play.ToUpperInvariant(),($play+'\'),($play+'/.'),($play+'/nested/..'),
        ($play+'\saves'),($play+'.'),(Join-Path $root 'runtime/gameplay/play./instance'),
        (Join-Path $root 'runtime/gameplay/survival/../play/instance'))){
    try{
        $null=& $entry -PreflightOnly -Survival -InstanceDirectory $path
        throw 'Accepted a normal Play path for Survival.'
    }catch{
        if(!$_.Exception.Message.StartsWith('Survival requires its own instance')){throw}
    }
}
Assert-SurvivalPlan @{} $play $false
Assert-SurvivalPlan @{NoSceneryCollision=$true} $play $false
Assert-SurvivalPlan @{Survival=$true} $survival $true
Assert-SurvivalPlan @{Survival=$true;InstanceDirectory=$isolated} $isolated $true
if(Test-Path -LiteralPath $isolated){throw 'A preflight created the test instance.'}
Write-Output 'PASS Survival and regular Play preflight, switch forwarding, path aliases and isolated override (no game or save changes).'
