# Survival mineral survey through ordinary Minecraft chat on a slope.
[CmdletBinding()]
param([string]$JavaHome='C:/Program Files/Java/jdk-24',[string]$ReceiverPath,[string]$SurveyPatch)
. (Join-Path $PSScriptRoot 'powershell7.ps1')
if($PSVersionTable.PSVersion.Major -lt 7){
 $code=Invoke-MineComePowerShell7 -ScriptPath $PSCommandPath -BoundParameters $PSBoundParameters
 if($code -ne 0){throw "Survey check failed with exit code $code"}
 return
}
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayScenario.ps1')

$commands=@('/minecome survey','/minecome survey iron','/minecome survey stone','/minecome survey diamond')
Invoke-MineComeGameplayScenario -Phase supplies-survey -JavaHome $JavaHome -ReceiverPath $ReceiverPath -SurveyPatch $SurveyPatch `
    -Stages @('survey') -Commands $commands -Verify {
    param($s,$f,$checks,$b,$folder)
    if(!$s.new_world -or !$s.survival_start -or !$s.starter_supplies -or $b.mineral_sites -ne 1 -or
       $b.new_mineral_sites -ne 1 -or $b.mineral_blocks -ne 9 -or $b.owned_count -ne 9 -or
       $b.survival_breaks -or $f.images[0].world_pixels -lt 1){
        throw 'Sloped outcrop missing or changed after survey.'
    }
    $messages=@(Get-Content -LiteralPath (Join-Path $folder 'client.log') | Where-Object {$_ -cmatch '\[CHAT\] (?:No diamond ore|(?:Iron ore|Coal ore|Stone) [0-9])'} |ForEach-Object {($_ -split '\[CHAT\] ')[-1]})
    if($messages.Count -ne 4 -or $messages[0] -cnotmatch '^(Coal|Iron) ore ' -or $messages[1] -cnotmatch '^Iron ore ' -or
       $messages[2] -cnotmatch '^Stone ' -or $messages[3] -cne 'No diamond ore loaded within 48 m. Explore farther and try again.'){
        throw "Survey feedback differs: $messages"
    }
    foreach($message in $messages[0..2]){
        if($message -cnotmatch '^(?<name>Coal ore|Iron ore|Stone) [0-9]+\.[0-9] m [a-z]+ at (?<x>-?\d+) (?<y>-?\d+) (?<z>-?\d+)\. Use [a-z ]+\.$'){throw 'Survey position missing.'}
        $pos="$($Matches.x), $($Matches.y), $($Matches.z)"
        $expected='minecraft:'+$Matches.name.ToLowerInvariant().Replace(' ','_')
        if($checks.blocks.$pos -cne $expected){throw "Wrong ore at $pos"}
    }
    Write-Output "SURVEY_PASS messages=4 blocks=9 iron=$($messages[1])"
}
