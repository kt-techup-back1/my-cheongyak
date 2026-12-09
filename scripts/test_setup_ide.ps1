#Requires -Version 5.1
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'setup-ide.ps1')
function Assert-True($Condition, [string]$Message) { if (-not $Condition) { throw $Message } }
# Exercise the production guard with synthetic process query results.
function Get-CimInstance { [pscustomobject]@{Name='idea64.exe';CommandLine='"C:\Program Files\IntelliJ IDEA\bin\idea64.exe" project'} }
$blocked = $false
try { Assert-IdeaClosed } catch { $blocked = $_.Exception.Message -like '*Close IntelliJ*' }
Assert-True $blocked 'Production guard did not block GUI process'
function Get-CimInstance { [pscustomobject]@{Name='idea64.exe';CommandLine='"C:\Program Files\IntelliJ IDEA\bin\idea64.exe" stdioMcpServer'} }
Assert-IdeaClosed
Remove-Item Function:Get-CimInstance
function Assert-IdeaClosed {} # Test only: allow isolated temporary config writes.
$dir = Join-Path ([IO.Path]::GetTempPath()) ('todo-test-' + [guid]::NewGuid())
$options = Join-Path $dir 'options'
[void][IO.Directory]::CreateDirectory($options)
$path = Join-Path $options 'editor.xml'
try {
    $original = '<application><!-- keep --><component name="Other"><option name="x" value="1"/></component><component name="TodoConfiguration"><pattern pattern="\btodo\b.*"/><filter name="personal"><pattern index="0"/></filter></component></application>'
    [IO.File]::WriteAllText($path,$original)
    $snapshot = Get-FileSnapshot $path
    Install-TodoFilters $dir
    Assert-True ((Get-FileSnapshot $path) -ceq $snapshot) 'Preview changed file'
    Install-TodoFilters $dir -Write
    $result = Get-FileSnapshot $path
    $doc = Read-EditorXml $path
    $component = $doc.SelectSingleNode("//component[@name='TodoConfiguration']")
    $patterns = @($component.SelectNodes('pattern'))
    Assert-True ($patterns.Count -eq 7) 'Pattern count'
    Assert-True ($component.SelectSingleNode("filter[@name='personal']/pattern").GetAttribute('index') -eq '0') 'Personal filter lost'
    Assert-True ($doc.SelectSingleNode("//component[@name='Other']/option").GetAttribute('value') -eq '1') 'Other setting lost'
    Assert-True ($null -ne $doc.SelectSingleNode('//comment()')) 'Comment lost'
    $filters = Get-TodoFilters
    foreach ($name in $filters.Keys) {
        $ref = $component.SelectSingleNode("filter[@name='$name']/pattern")
        Assert-True ($null -ne $ref) "Missing filter $name"
        Assert-True ($patterns[[int]$ref.GetAttribute('index')].GetAttribute('pattern') -ceq $filters[$name]) "Incorrect index $name"
    }
    Install-TodoFilters $dir -Write
    Assert-True ((Get-FileSnapshot $path) -ceq $result) 'Repeat changed file'
    $backups = @(Get-ChildItem -LiteralPath $options -Filter '*.bak')
    Assert-True ($backups.Count -eq 1) 'Backup count'
    Assert-True ((Get-FileSnapshot $backups[0].FullName) -ceq $snapshot) 'Backup contents'
    $first = @($filters.Keys)[0]
    $component.SelectSingleNode("filter[@name='$first']/pattern").SetAttribute('index','0')
    $doc.Save($path)
    $conflict = Get-FileSnapshot $path
    $failed = $false
    try { Install-TodoFilters $dir -Write } catch { $failed = $_.Exception.Message -like '*conflicts*' }
    Assert-True $failed 'Conflict not detected'
    Assert-True ((Get-FileSnapshot $path) -ceq $conflict) 'Conflict changed file'
    $exe = '"C:\Program Files\IntelliJ IDEA\bin\idea64.exe"'
    Assert-True (-not (Test-IdeaProcess @{Name='idea64.exe';CommandLine="$exe stdioMcpServer"})) 'Proxy blocked'
    Assert-True (Test-IdeaProcess @{Name='idea64.exe';CommandLine="$exe project"}) 'GUI not blocked'
    Assert-True (Test-IdeaProcess @{Name='idea64.exe';CommandLine=$null}) 'Unknown process not blocked'
    Assert-True (Test-IdeaProcess @{Name='idea64.exe';CommandLine="$exe stdioMcpServer extra"}) 'Unsafe proxy match'
    [IO.File]::Delete($path)
    Install-TodoFilters $dir -Write
    $doc = Read-EditorXml $path
    Assert-True (@($doc.SelectNodes('//component/pattern')).Count -eq 8) 'Default patterns missing'
    Write-Host 'PASS: preview, merge, preservation, filters, backup, idempotence, conflict, process detection, missing config'
} finally { Remove-Item -LiteralPath $dir -Recurse -Force }
