#Requires -Version 7.3
# Offline host coverage, streamed proof and native batch regression tests.
$ErrorActionPreference='Stop';Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'GameplayTerrainHost.ps1')
$folder=[IO.Directory]::CreateTempSubdirectory('minecome-coverage-reader-').FullName
$manifest=Join-Path $folder 'coverage.json'
$checked=0
function Confirm-ReaderCase([bool]$Condition,[string]$Reason){
    if(-not $Condition){throw $Reason}
    $script:checked++
}
function Deny-ReaderCase([scriptblock]$Action,[string]$Reason){
    try{& $Action | Out-Null}catch{$script:checked++;return}
    throw "Accepted $Reason"
}
function New-ReaderData([int]$X,[int]$Z,[double]$Height=56,[double]$OriginY=2040){
    $cx=120+8*$X;$cy=$OriginY-8*$Z
    $points=for($i=0;$i -lt 81;$i++){
        [pscustomobject]@{index=$i+1;x=$cx+$i%9-4;y=$cy+[Math]::Floor($i/9)-4;z=$Height;nx=0;ny=0;nz=1}
    }
    [pscustomobject]@{schema=1;run='b'*32;grid_size=9;spacing=1;walking_area='wide'
        center=[pscustomobject]@{x=$cx;y=$cy;z=56};points=$points;provenance=[pscustomobject]@{kind='standalone_fixture'}}
}
function New-ReaderEntry([int]$X,[int]$Z,$Data){
    $json=$Data|ConvertTo-Json -Compress -Depth 8
    [pscustomobject]@{tx=$X;tz=$Z;sha256=(Get-GameplayTerrainHash $json);json=$json}
}
function Convert-ReaderData([int]$X,[int]$Z,$Data,$Origin=$base){
    $tile=New-ReaderEntry $X $Z $Data
    ConvertTo-GameplayTerrainTile $X $Z $tile.json $tile.sha256 $Origin
}
function Write-ReaderSegment([byte[]]$Bytes){
    $hash=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($Bytes)).ToLowerInvariant()
    [IO.File]::WriteAllBytes((Join-Path $folder "segment-$hash.json"),$Bytes)
    $hash
}
function Open-ReaderCoverage($Record){
    [IO.File]::WriteAllText($manifest,($Record|ConvertTo-Json -Depth 8 -Compress))
    Read-GameplayTerrainCoverage $manifest $identity $base
}
function Get-ReaderProof([int]$Count){
    # Independent construction of the original v1 proof including the base.
    $lines=foreach($tile in $entries[0..$Count]){"$($tile.tx),$($tile.tz):$($tile.sha256)"}
    Get-GameplayTerrainHash ("minecome_gameplay_coverage_v1`n"+$base.Sha256+"`n"+($lines -join "`n")+"`n")
}
try{
    $entries=@(for($x=0;$x -le 66;$x++){New-ReaderEntry $x 0 (New-ReaderData $x 0)})
    $base=$entries[0];$base|Add-Member NoteProperty Data ($base.json|ConvertFrom-Json)
    $identity=[pscustomobject]@{WorldId='11111111-1111-4111-8111-111111111111';PatchRun=$base.Data.run;PatchHash=$base.Sha256}
    $fresh=Read-GameplayTerrainCoverage $manifest $identity $base
    Confirm-ReaderCase ($fresh.Generation -eq 0 -and $fresh.Digest -ceq (Get-ReaderProof 0)) 'First attachment should retain the base without a manifest'
    $fresh.Known.Dispose()
    $root=[ordered]@{schema=1;kind='minecome_gameplay_coverage_v1';world_id=$identity.WorldId;patch_run=$identity.PatchRun
        patch_sha256=$identity.PatchHash;generation=63;digest=(Get-ReaderProof 63);tiles=$entries[1..63]}
    $old=Open-ReaderCoverage $root
    Confirm-ReaderCase ($old.Known.Count -eq 64 -and [object]::ReferenceEquals($old.Tiles[0],$base)) 'v1 admission changed base identity'
    $old.Known.Dispose()
    $root.tiles=$entries[1..64];$root.generation=64;$root.digest=Get-ReaderProof 64
    Deny-ReaderCase {Open-ReaderCoverage $root} '64 v1 entries'
    $parts=@(foreach($first in 1,33){
        $json=@{tiles=$entries[$first..($first+31)]}|ConvertTo-Json -Depth 8 -Compress
        Write-ReaderSegment ([Text.Encoding]::UTF8.GetBytes($json))
    })
    $root.schema=2;$root.kind='minecome_gameplay_coverage_v2';$root.segments=$parts;$root.tiles=@()
    $full=Open-ReaderCoverage $root
    Confirm-ReaderCase ($full.Generation -eq 64 -and $full.Digest -ceq $root.digest) 'Empty v2 tail differs'
    $full.Known.Dispose()
    [IO.File]::Delete($manifest)
    Deny-ReaderCase {Read-GameplayTerrainCoverage $manifest $identity $base} 'missing manifest with saved terrain segments'
    Confirm-ReaderCase (![IO.File]::Exists($manifest)) 'Missing manifest was replaced'
    $restored=Open-ReaderCoverage $root
    Confirm-ReaderCase ($restored.Generation -eq 64 -and $restored.Digest -ceq $root.digest) 'Restoring the manifest should recover the original route'
    $restored.Known.Dispose()
    $root.generation=65;$root.digest=Get-ReaderProof 65;$root.tiles=@($entries[65])
    $state=Open-ReaderCoverage $root
    Confirm-ReaderCase ($state.Known.Count -eq 66 -and $state.Digest -ceq $root.digest -and
        $state.Known.ContainsKey('65,0') -and !$state.Tiles[1].Json -and !$state.Tiles[65].Json) 'v2 tail or compact border index differs'
    $candidate=Convert-ReaderData 66 0 (New-ReaderData 66 0)
    Confirm-ReaderCase ($candidate.Data.points.Count -eq 81) 'In-flight tile data view is missing'
    Deny-ReaderCase {$state.Known.Acknowledge($state.Tiles,$candidate,('f'*64))} 'wrong cumulative ACK proof'
    Confirm-ReaderCase ($state.Known.Count -eq 66 -and $state.Tiles.Count -eq 66) 'Rejected ACK mutated coverage'
    $next=Get-ReaderProof 66
    Confirm-ReaderCase ($state.Known.Acknowledge($state.Tiles,$candidate,$next) -ceq $next -and
        $state.Known.Count -eq 67 -and $state.Tiles.Count -eq 67) 'Failed ACK poisoned the accepted prefix'
    $state.Known.Dispose()
    foreach($bad in @(('f'*64),$parts[0].ToUpperInvariant(),'../outside',$parts[1])){
        $root.segments=@($bad,$parts[1]);Deny-ReaderCase {Open-ReaderCoverage $root} 'invalid segment reference or order'
    }
    $root.segments=$parts;$root.generation=64
    Deny-ReaderCase {Open-ReaderCoverage $root} 'incorrect total generation'
    $root.generation=65;$root.digest='f'*64
    Deny-ReaderCase {Open-ReaderCoverage $root} 'incorrect root digest'
    $root.digest=Get-ReaderProof 65
    foreach($bad in @(@{tiles=$entries[1..31]},@{tiles=$entries[1..33]},@{tiles=$entries[1..32];extra=0})){
        $hash=Write-ReaderSegment ([Text.Encoding]::UTF8.GetBytes(($bad|ConvertTo-Json -Depth 8 -Compress)))
        $root.segments=@($hash,$parts[1]);Deny-ReaderCase {Open-ReaderCoverage $root} 'invalid segment shape'
    }
    $corrupt=Write-ReaderSegment ([byte[]](0x7b,0x22,0xff,0x22,0x3a,0x31,0x7d))
    $root.segments=@($corrupt,$parts[1]);Deny-ReaderCase {Open-ReaderCoverage $root} 'non-UTF8 segment'
    $root.segments=$parts
    [IO.File]::AppendAllText((Join-Path $folder "segment-$($parts[0]).json"),' ')
    Deny-ReaderCase {Open-ReaderCoverage $root} 'segment bytes changed behind the same name'
    # A tolerated displacement on each cardinal edge must not conceal a
    # two-tolerance displacement across the shared diagonal corner.
    $known=[Collections.Generic.Dictionary[string,object]]::new()
    $known.Add('0,0',$base)
    $east=New-ReaderData 1 0;$east.points[0].z+=.00009
    $known.Add('1,0',(Convert-ReaderData 1 0 $east))
    $corner=New-ReaderData 1 1;$corner.points[72].z+=.00018
    Confirm-ReaderCase (-not (Test-GameplayTerrainConnection $known (Convert-ReaderData 1 1 $corner))) 'Diagonal seam drift accepted'
    $fraction=New-ReaderData 0 0 56 2044.6510009765625
    $other=New-ReaderData 0 -1 56 2044.6510009765625
    foreach($p in $other.points){$p.y=[double][single]$p.y}
    $origin=New-ReaderEntry 0 0 $fraction;$origin|Add-Member NoteProperty Data $fraction
    $known.Clear();$known.Add('0,0',$origin)
    Confirm-ReaderCase ((Test-GameplayTerrainConnection $known (Convert-ReaderData 0 -1 $other $origin))) 'Valid float32 seam refused'
    foreach($h in -64,280){
        $tile=New-ReaderData 1024 -1024 $h
        $tile.points[0].nx=[Math]::Sqrt(.96);$tile.points[0].nz=.2
        [void](Convert-ReaderData 1024 -1024 $tile)
    }
    Deny-ReaderCase {Convert-ReaderData 1025 0 (New-ReaderData 1025 0)} 'large offset'
    foreach($bad in '1.0000000000000000000000000000001','1, "index":1','"1"'){
        $raw=$entries[1].json.Replace('"index":1,','"index":'+$bad+',')
        Deny-ReaderCase {ConvertTo-GameplayTerrainTile 1 0 $raw (Get-GameplayTerrainHash $raw) $base} 'invalid or duplicate point integer'
    }
    foreach($h in -64.001,280.001){Deny-ReaderCase {Convert-ReaderData 1 0 (New-ReaderData 1 0 $h)} 'outside vertical limits'}
    $tile=New-ReaderData 1 0;$tile.points[0].z=58
    [void](Convert-ReaderData 1 0 $tile)
    $tile.points[0].z=64;$tile.points[0].nx=[Math]::Sqrt(.99);$tile.points[0].nz=.1
    [void](Convert-ReaderData 1 0 $tile)
    $tile.points[0].nz=.099;Deny-ReaderCase {Convert-ReaderData 1 0 $tile} 'overhanging slope'
    $tile.points[0].nz=.1;$tile.points[0].z=64.001;Deny-ReaderCase {Convert-ReaderData 1 0 $tile} 'step over eight metres'
    $tile=New-ReaderData 0 0;$tile.points[0].z=56.501
    Deny-ReaderCase {Convert-ReaderData 0 0 $tile} 'relaxed base step'
    $batch=(New-ReaderData 1 0).points[0..8]
    foreach($bad in '1',$false,[double]::NaN,[double]::PositiveInfinity){
        $batch[8].nz=$bad
        Deny-ReaderCase {[MineCome.Probes.GameplayTerrainReader]::ValidateBatch($batch,1)} 'invalid native sample type'
    }
    $batch[8].nz=1;$batch[8]|Add-Member NoteProperty extra 0
    Deny-ReaderCase {[MineCome.Probes.GameplayTerrainReader]::ValidateBatch($batch,1)} 'extra native sample field'
    Write-Output "PASS $checked terrain reader checks (no game/network)"
}finally{
    $fullPath=[IO.Path]::GetFullPath($folder)
    if([IO.Path]::GetDirectoryName($fullPath) -ne [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetTempPath()) -or
            [IO.Path]::GetFileName($fullPath) -notlike 'minecome-coverage-reader-*'){throw 'Refused unexpected fixture cleanup target.'}
    foreach($file in [IO.Directory]::EnumerateFiles($fullPath)){[IO.File]::Delete($file)}
    [IO.Directory]::Delete($fullPath)
}
