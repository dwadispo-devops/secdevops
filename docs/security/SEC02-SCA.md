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
- Scan Maven/NVD a valider dans GitHub Actions.
- Presence du secret NVD_API_KEY a confirmer.
- Validation CI distante en attente de la PR.
- Aucun changement Docker ou code metier.
