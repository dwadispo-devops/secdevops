# TEST01 : tests de bout en bout (Playwright) contre le staging

## 1. Objectif

Vérifier automatiquement, après chaque déploiement du staging, que les parcours réels des utilisateurs fonctionnent, et bloquer la chaîne si l'un d'eux casse.

## 2. Fonctionnement

| Étape | Détail |
|---|---|
| tests | `frontend/e2e/` : accueil, page protégée, inscription puis connexion, mauvais mot de passe, alertes de stock, documentation des API, page Swagger |
| image | `ghcr.io/dwadispo-devops/e2e` : image officielle Playwright 1.66.0, utilisateur `pwuser` (uid 1001), seuls `playwright.config.ts` et `e2e/` copiés |
| construction | job CI `package (e2e)` : construite sur les PR du frontend, publiée sur chaque push ; le job `deploy` l'attend |
| version | listée dans `images:` de la kustomization : le bot la met à jour avec les services |
| exécution | Job `e2e-playwright`, hook Argo CD `PostSync`, vague 1 (après ZAP, vague 0) |
| barrière | `backoffLimit: 0` : un test en échec rend la synchronisation `Failed` (notification Slack, compté par DORA) |
| chemin | par l'Ingress (`traefik.kube-system.svc.cluster.local`), comme les utilisateurs |
| sécurité du Job | Pod Security Standards `restricted` : non-root, `seccompProfile: RuntimeDefault`, aucune capability, pas d'élévation de privilèges |

Résultat : 6 tests réussis, 1 ignoré (page Swagger désactivée sur le staging par `SWAGGER_ENABLED=false`), environ 1 min.

## 3. Adaptations des tests (écrits en novembre pour l'environnement local)

| Adaptation | Raison |
|---|---|
| adresse configurable (`E2E_BASE_URL`, `E2E_API_URL`) ; `ng serve` seulement en local | viser le staging |
| e-mails de test en `@example.com` | domaine réservé (RFC 2606), CDC §7.3 |
| accès au profil par le menu | l'interface a évolué |
| géolocalisation simulée (`page.addInitScript`) | le staging est en HTTP : le navigateur bloque l'API de géolocalisation hors contexte sécurisé, et l'option Chromium `--unsafely-treat-insecure-origin-as-secure` est ignorée en mode headless |
| test de la page Swagger ignoré si `E2E_SWAGGER_UI=false` | page volontairement désactivée sur le staging |

## 4. Découvertes faites par les tests

### 4.1 Défaut corrigé : SEC06 déconnectait les utilisateurs

La limitation anti-force brute (nginx, 10 requêtes/min par IP, rafale 5) couvrait aussi `GET /api/auth/me`, appelé à chaque page protégée. Un utilisateur qui ouvrait 4 à 5 pages en moins de 30 s recevait un 429 et il était déconnecté.

Correction (PR #45, relecteur : propriétaire de SEC06) : `GET /api/auth/me` exclu de la zone d'authentification. Preuve après déploiement : 15 lectures du profil rapprochées donnent 15 × 401 ; 8 tentatives de connexion donnent 6 × 401 puis 429.

### 4.2 Limite à traiter : contrôle CORS dépendant du port 80

Depuis `frontend:8080`, les POST d'authentification recevaient 403, quelle que soit l'origine. Par l'Ingress, avec son origine, ils sont acceptés (401 pour un compte inexistant).

La gateway (CORS de SEC06, liste d'origines vide) n'accepte que la même origine, reconstituée en port 80 car nginx transmet un `X-Forwarded-Port` vide.

Aucun impact aujourd'hui (les utilisateurs passent par l'Ingress, port 80), mais une exposition en HTTPS ou sur un autre port ferait refuser les formulaires. À corriger avec le propriétaire de SEC06 (liste d'origines explicite par environnement ou transmission du port réel).

### 4.3 Comportement d'Argo CD : un hook seul ne déclenche pas de synchronisation

Les hooks sont exclus de la comparaison entre Git et le cluster. Ajouter ou modifier uniquement un hook ne rend pas l'application `OutOfSync` : il s'exécute au prochain déploiement (commit du bot), ou par une synchronisation manuelle.

## 5. Limites

- Chaque exécution crée des comptes patients fictifs (`@example.com`) dans la base du staging ; nettoyage à prévoir.
- Image de tests non soumise au scan Trivy bloquant (outil de test, jamais exposé aux utilisateurs) ; environ 2 Go, téléchargée une fois par la VM puis mise en cache.
- Page Swagger non testée sur le staging (désactivée).

## 6. Références

PR : secdevops #45 (SEC06), #46 (tests et image) ; secdevops-deploiement #21 (hook), #22 (passage par l'Ingress).
