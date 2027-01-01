#Requires -Version 7.3
# Check the private item and effect IDs before starting a Play session.
# Never substitute stock quest items or quest buffs.
function Assert-GameplayOutfitTables([string]$GameRoot){
    $path=Join-Path $GameRoot 'Mods/minecome/Data/minecome-diagnostics.pak'
    $zip=[IO.Compression.ZipFile]::OpenRead($path)
    try{
        foreach($name in 'Libs/Tables/item/item__minecome.xml','Libs/Tables/rpg/buff__minecome.xml'){
            $entry=$zip.GetEntry($name)
            $source=Join-Path $PSScriptRoot "../kcd2/lua/data/$name"
            $matchesSource=$false
            if($entry -and $entry.Length -lt 65536){
                $stream=$entry.Open()
                try{
                    $reader=[IO.StreamReader]::new($stream,[Text.UTF8Encoding]::new($false,$true))
                    try{$actual=$reader.ReadToEnd().Replace("`r`n","`n")}finally{$reader.Dispose()}
                }finally{$stream.Dispose()}
                $matchesSource=($actual -ceq [IO.File]::ReadAllText($source).Replace("`r`n","`n"))
            }
            if(!$matchesSource){throw "The MineCome armour tables need updating. Close KCD2 and run & './scripts/Stage-LuaDiagnostics.ps1' -GameRoot '$GameRoot' -UpdateOwned -WithBlockAssets from the project directory."}
        }
    }finally{$zip.Dispose()}
}
