# 本地静态文件服务器（PowerShell，无第三方依赖）
# 用法: powershell -ExecutionPolicy Bypass -File serve.ps1 -Root "<目录>" -Port 8899
param(
  [string]$Root = 'D:\MiniMaxCode\Mate70离线听书\tools\preview',
  [int]$Port = 8899
)

$ErrorActionPreference = 'Stop'
$listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback, $Port)
$listener.Start()
Write-Output "serving $Root on http://127.0.0.1:$Port"

$mime = @{
  'html' = 'text/html; charset=utf-8'
  'js'   = 'application/javascript; charset=utf-8'
  'css'  = 'text/css; charset=utf-8'
  'json' = 'application/json; charset=utf-8'
  'png'  = 'image/png'
  'jpg'  = 'image/jpeg'
  'svg'  = 'image/svg+xml'
  'wav'  = 'audio/wav'
  'md'   = 'text/plain; charset=utf-8'
}

while ($true) {
  $client = $listener.AcceptTcpClient()
  try {
    $stream = $client.GetStream()
    $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::ASCII, $false, 1024, $true)
    $requestLine = $reader.ReadLine()
    if ($null -eq $requestLine) { $client.Close(); continue }
    while ($null -ne $reader.ReadLine() -and $reader.Peek() -ne -1) { }
    $reader.Dispose()

    $path = '/'
    if ($requestLine -match '^\S+\s+(\S+)') { $path = $matches[1] }
    $path = $path.Split('?')[0]
    if ($path -eq '/') { $path = '/index.html' }
    $relative = $path.TrimStart('/') -replace '/', '\'
    $full = [System.IO.Path]::GetFullPath((Join-Path $Root $relative))

    if (-not $full.StartsWith([System.IO.Path]::GetFullPath($Root)) -or -not (Test-Path -LiteralPath $full -PathType Leaf)) {
      $body = [System.Text.Encoding]::UTF8.GetBytes('404 Not Found')
      $header = "HTTP/1.1 404 Not Found`r`nContent-Type: text/plain; charset=utf-8`r`nContent-Length: $($body.Length)`r`nConnection: close`r`n`r`n"
      $hb = [System.Text.Encoding]::ASCII.GetBytes($header)
      $stream.Write($hb, 0, $hb.Length)
      $stream.Write($body, 0, $body.Length)
      $stream.Flush()
      $client.Close()
      continue
    }

    $ext = [System.IO.Path]::GetExtension($full).TrimStart('.').ToLower()
    $type = if ($mime.ContainsKey($ext)) { $mime[$ext] } else { 'application/octet-stream' }
    $bytes = [System.IO.File]::ReadAllBytes($full)
    $header = "HTTP/1.1 200 OK`r`nContent-Type: $type`r`nContent-Length: $($bytes.Length)`r`nCache-Control: no-store`r`nConnection: close`r`n`r`n"
    $hb = [System.Text.Encoding]::ASCII.GetBytes($header)
    $stream.Write($hb, 0, $hb.Length)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Flush()
  } catch {
    Write-Output "request error: $($_.Exception.Message)"
  } finally {
    $client.Close()
  }
}
