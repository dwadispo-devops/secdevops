#!/usr/bin/env bash
# DO06 - Supervision : état de santé de tous les microservices DwaDispo.
# Interroge /actuator/health/liveness, /actuator/health/readiness et /actuator/info de chaque service.
# Code de sortie 0 si tout est prêt, 1 sinon (utilisable dans un pipeline).
#
# Usage : ./scripts/supervision.sh [hote]        (par défaut : localhost)
set -u
HOTE="${1:-localhost}"
DELAI=5
SERVICES="eureka-server:8761 api-gateway:8080 auth-service:8081 pharmacy-service:8082 medication-service:8083 prescription-service:8085"

statut() {
  # Affiche UP, DOWN (code HTTP) ou INJOIGNABLE
  local corps code
  corps=$(curl -s -m "$DELAI" -w '\n%{http_code}' "$1") || { echo "INJOIGNABLE"; return; }
  code=$(echo "$corps" | tail -n1)
  if [ "$code" = "200" ]; then echo "$corps" | head -n1 | grep -o '"status" *: *"[A-Z_]*"' | cut -d'"' -f4
  else echo "DOWN ($code)"; fi
}

tous_prets=0
printf "%-22s %-6s %-15s %-15s %-10s %s\n" "SERVICE" "PORT" "VIVANT" "PRET" "TEMPS ms" "VERSION"
for entree in $SERVICES; do
  nom="${entree%%:*}"; port="${entree##*:}"
  base="http://$HOTE:$port/actuator"
  vie=$(statut "$base/health/liveness")
  debut=$(date +%s%3N)
  pret=$(statut "$base/health/readiness")
  duree=$(( $(date +%s%3N) - debut ))
  version=$(curl -s -m "$DELAI" "$base/info" | grep -o '"version" *: *"[^"]*"' | cut -d'"' -f4)
  [ "$pret" = "UP" ] || tous_prets=1
  printf "%-22s %-6s %-15s %-15s %-10s %s\n" "$nom" "$port" "$vie" "$pret" "$duree" "${version:--}"
done

if [ "$tous_prets" -eq 0 ]; then echo "Tous les services sont prets."; else
  echo "Au moins un service n'est pas pret : voir 'docker compose ps' et 'docker compose logs <service>'."; fi
exit "$tous_prets"
