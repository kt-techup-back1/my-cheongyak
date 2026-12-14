#Requires -Version 5.1
[CmdletBinding()]
param([string]$ConfigDir, [switch]$Apply)
$ErrorActionPreference = 'Stop'

function Get-TodoFilters {
    $filters = [ordered]@{}
    foreach ($name in @('김한욱','강영훈','김동윤','심민승','박상민')) {
        $filters["마이청약: $name"] = '\bTODO\(' + $name + ',\s*#[0-9]+\):.*'
    }
    $filters['마이청약: 미배정'] = '\bTODO:\s*.*'
    return $filters
}

function Find-IdeaConfig {
    $base = Join-Path $env:APPDATA 'JetBrains'
    $candidates = @(Get-ChildItem -LiteralPath $base -Directory | ForEach-Object {
        if ($_.Name -match '^(?:IntelliJIdea|IdeaIC)(\d{4}(?:\.\d+)+)$') {
            $version = [version]$Matches[1]
            if (Test-Path -LiteralPath (Join-Path $_.FullName 'options') -PathType Container) {
                [pscustomobject]@{ Version = $version; Path = $_.FullName }
            }
        }
    } | Sort-Object Version -Descending)
    if ($candidates.Count -eq 0) { throw 'IntelliJ config not found. Specify -ConfigDir.' }
    if ($candidates.Count -gt 1 -and $candidates[0].Version -eq $candidates[1].Version) {
        throw 'Multiple latest IntelliJ configs. Specify -ConfigDir.'
    }
    return $candidates[0].Path
}

function Test-IdeaProcess($Process) {
    if ($Process.Name -notin @('idea.exe','idea64.exe','idea64a.exe')) { return $false }
    return ($Process.CommandLine -notmatch '^\s*(?:"[^"]*\\idea(?:64a?)?\.exe"|[^\s"]*\\idea(?:64a?)?\.exe)\s+stdioMcpServer\s*$')
}

function Assert-IdeaClosed {
    foreach ($p in @(Get-CimInstance Win32_Process -Filter "Name='idea.exe' OR Name='idea64.exe' OR Name='idea64a.exe'")) {
        if (Test-IdeaProcess $p) { throw 'Close IntelliJ IDEA completely before applying.' }
    }
}

function Add-XmlNode($Parent, [string]$Tag, [string]$Attribute, [string]$Value) {
    $node = $Parent.OwnerDocument.CreateElement($Tag)
    $node.SetAttribute($Attribute, $Value)
    [void]$Parent.AppendChild($node)
    return $node
}

function Merge-TodoFilters([xml]$Doc) {
    $root = $Doc.DocumentElement
    if ($root.Name -cne 'application') { throw 'Unexpected editor.xml root.' }
    $components = @($root.SelectNodes("./component[@name='TodoConfiguration']"))
    if ($components.Count -gt 1) { throw 'Multiple TodoConfiguration components.' }
    if ($components.Count -eq 0) {
        $component = Add-XmlNode $root 'component' 'name' 'TodoConfiguration'
        foreach ($regex in @('\btodo\b.*','\bfixme\b.*')) {
            [void](Add-XmlNode $component 'pattern' 'pattern' $regex)
        }
    } else { $component = $components[0] }
    $filters = Get-TodoFilters
    foreach ($name in $filters.Keys) {
        $regex = $filters[$name]
        $patterns = @($component.SelectNodes('./pattern'))
        $indices = @(for ($i=0; $i -lt $patterns.Count; $i++) {
            if ($patterns[$i].GetAttribute('pattern') -ceq $regex) { $i }
        })
        $existing = @($component.SelectNodes('./filter') | Where-Object { $_.GetAttribute('name') -ceq $name })
        if ($existing.Count -gt 0) {
            if ($existing.Count -ne 1) { throw "Duplicate filter: $name" }
            $refs = @($existing[0].SelectNodes('./pattern'))
            if ($refs.Count -eq 1 -and $refs[0].GetAttribute('index') -cin @($indices | ForEach-Object { [string]$_ })) { continue }
            throw "Existing personal filter conflicts: $name"
        }
        if ($indices.Count -gt 0) { $index = $indices[0] }
        else {
            $index = $patterns.Count
            $node = $Doc.CreateElement('pattern')
            $node.SetAttribute('pattern', $regex)
            if ($patterns.Count -gt 0) { [void]$component.InsertAfter($node, $patterns[-1]) }
            else { [void]$component.PrependChild($node) }
        }
        $filter = Add-XmlNode $component 'filter' 'name' $name
        [void](Add-XmlNode $filter 'pattern' 'index' ([string]$index))
        $name
    }
}

function Read-EditorXml([string]$Path) {
    $doc = New-Object System.Xml.XmlDocument
    $doc.PreserveWhitespace = $true
    $doc.XmlResolver = $null
    if ([IO.File]::Exists($Path)) {
        $settings = New-Object System.Xml.XmlReaderSettings
        $settings.DtdProcessing = [System.Xml.DtdProcessing]::Prohibit
        $settings.XmlResolver = $null
        $reader = [System.Xml.XmlReader]::Create($Path, $settings)
        try { $doc.Load($reader) } finally { $reader.Dispose() }
    } else { $doc.LoadXml('<application/>') }
    return ,$doc
}

function Get-FileSnapshot([string]$Path) {
    if (Test-Path -LiteralPath $Path) {
        $item = Get-Item -LiteralPath $Path -Force
        if ($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw "Refusing non-regular file: $Path"
        }
        return [Convert]::ToBase64String([IO.File]::ReadAllBytes($Path))
    }
    return $null
}

function Install-TodoFilters([string]$Directory, [switch]$Write) {
    if (-not $Directory) { $Directory = Find-IdeaConfig }
    $options = Join-Path $Directory 'options'
    if (-not (Test-Path -LiteralPath $options -PathType Container)) { throw "Invalid config: $Directory" }
    $options = (Resolve-Path -LiteralPath $options).Path
    $path = Join-Path $options 'editor.xml'
    $original = Get-FileSnapshot $path
    $doc = Read-EditorXml $path
    $changes = @(Merge-TodoFilters $doc)
    Write-Host "Target: $path"
    foreach ($name in $changes) { Write-Host "  + $name" }
    if ($changes.Count -eq 0) { Write-Host 'Already installed; no changes.'; return }
    if (-not $Write) { Write-Host 'Preview only. Close IntelliJ and run with -Apply.'; return }
    Assert-IdeaClosed
    $tmp = Join-Path $options ('.mycheongyak-' + [guid]::NewGuid() + '.tmp')
    try {
        $settings = New-Object System.Xml.XmlWriterSettings
        $settings.Encoding = New-Object System.Text.UTF8Encoding($false)
        $writer = [System.Xml.XmlWriter]::Create($tmp, $settings)
        try { $doc.Save($writer) } finally { $writer.Dispose() }
        Assert-IdeaClosed
        if ((Get-FileSnapshot $path) -cne $original) { throw 'editor.xml changed concurrently. Retry.' }
        if ($null -ne $original) {
            $backup = Join-Path $options ('editor.xml.mycheongyak-' + (Get-Date -Format 'yyyyMMdd-HHmmss-fffffff') + '-' + [guid]::NewGuid() + '.bak')
            [IO.File]::Replace($tmp, $path, $backup)
            Write-Host "Backup: $backup"
        } else { [IO.File]::Move($tmp, $path) }
    } finally {
        if ([IO.File]::Exists($tmp)) { [IO.File]::Delete($tmp) }
    }
    Write-Host 'Installed. Start IntelliJ and select your TODO filter.'
}

if ($MyInvocation.InvocationName -ne '.') {
    try {
        Install-TodoFilters -Directory $ConfigDir -Write:$Apply
        exit 0
    } catch {
        Write-Host "ERROR: $($_.Exception.Message)" -ForegroundColor Red
        exit 1
    }
}
