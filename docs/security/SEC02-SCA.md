# DEVOPS-50 - SEC02 : Software Composition Analysis

## Implementation

- OWASP Dependency-Check Maven 12.1.8.
- Analyse des six microservices Maven.
- Seuil bloquant Maven : CVSS >= 7.
- Analyse frontend avec npm audit.
- Seuil bloquant npm : high et critical.
- Rapports Maven HTML et JSON.
- Rapport npm JSON.
- Conservation des rapports CI pendant 7 jours.
- Integration des controles SCA dans GitHub Actions.
- Utilisation du secret GitHub Actions NVD_API_KEY.
- Jobs SCA Maven limites a deux executions paralleles pour reduire les pointes de requetes.
- Cache GitHub Actions de la base locale OWASP Dependency-Check partage entre les jobs.
- Retry limite de Maven Wagon pour les erreurs transitoires de resolution HTTP.

## Corrections frontend

- Mise a jour Angular vers 22.3.3.
- Angular Build et CLI vers 22.3.1.
- Mise a jour des dependances transitives.
- Reconstruction du package-lock.json.

## Validation locale

- Audit initial : 7 vulnerabilites.
- Audit final : 0 vulnerabilite.
- Installation npm ci : OK.
- Build Angular : OK.
- Tests Angular : 204/204 OK.
- Fichiers de tests : 27/27 OK.
- Git diff --check : OK.

## Limites

- Avertissements SCSS et CommonJS non bloquants.
- Avertissement de deprecation dts-resolver.
- Scan Maven/NVD a revalider dans GitHub Actions apres configuration du secret NVD_API_KEY.
- Le secret NVD_API_KEY est reference par le workflow mais n'etait pas present dans les secrets du depot lors du diagnostic.
- Le run CI du 14/12/2026 a confirme des erreurs NVD pour cinq services et une reponse HTTP 429 Maven Central pour medication-service.
- La version OWASP Dependency-Check Maven 12.1.8 existe bien dans Maven Central.
- Validation CI distante en attente de la PR.
- Aucun changement Docker ou code metier.
