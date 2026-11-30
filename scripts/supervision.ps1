<#
  DO06 - Supervision : état de santé de tous les microservices DwaDispo.

  Interroge /actuator/health/liveness, /actuator/health/readiness et /actuator/info de chaque service
  et affiche un tableau. Code de sortie 0 si tout est prêt, 1 sinon (utilisable dans un pipeline).

  Usage (depuis la racine du projet, services démarrés avec docker compose up) :
    powershell -ExecutionPolicy Bypass -File scripts\supervision.ps1
    powershell -ExecutionPolicy Bypass -File scripts\supervision.ps1 -Hote 192.168.1.20
#>
param(
    [string]$Hote = "localhost",
    [int]$DelaiSecondes = 5
)

$services = [ordered]@{
    "eureka-server"        = 8761
    "api-gateway"          = 8080
    "auth-service"         = 8081
    "pharmacy-service"     = 8082
    "medication-service"   = 8083
    "prescription-service" = 8085
}

function Interroger([string]$url) {
    $chrono = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        $r = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec $DelaiSecondes
        $chrono.Stop()
        $statut = ($r.Content | ConvertFrom-Json).status
        return @{ Statut = $statut; Ms = $chrono.ElapsedMilliseconds; Corps = $r.Content }
    } catch {
        $chrono.Stop()
        $code = $_.Exception.Response.StatusCode.value__
        if ($code) { return @{ Statut = "DOWN ($code)"; Ms = $chrono.ElapsedMilliseconds; Corps = $null } }
        return @{ Statut = "INJOIGNABLE"; Ms = $chrono.ElapsedMilliseconds; Corps = $null }
    }
}

$lignes = @()
$tousPrets = $true
foreach ($nom in $services.Keys) {
    $base = "http://${Hote}:$($services[$nom])/actuator"
    $vie = Interroger "$base/health/liveness"
    $pret = Interroger "$base/health/readiness"
    $version = "-"
    try { $version = (Invoke-RestMethod -Uri "$base/info" -TimeoutSec $DelaiSecondes).app.version } catch { }
    if ($pret.Statut -ne "UP") { $tousPrets = $false }
    $lignes += [pscustomobject]@{
        Service   = $nom
        Port      = $services[$nom]
        Vivant    = $vie.Statut
        Pret      = $pret.Statut
        "Temps ms" = $pret.Ms
        Version   = $version
    }
}

$lignes | Format-Table -AutoSize
if ($tousPrets) {
    Write-Host "Tous les services sont prets." -ForegroundColor Green
    exit 0
}
Write-Host "Au moins un service n'est pas pret : voir 'docker compose ps' et 'docker compose logs <service>'." -ForegroundColor Red
exit 1
