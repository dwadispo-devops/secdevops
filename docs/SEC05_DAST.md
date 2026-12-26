# SEC05 — Analyse dynamique de sécurité (DAST) avec OWASP ZAP

Ticket : DEVOPS-53 · Sprint 6 · Responsable : Fatima Ezzahra ENNASSIRI

## 1. Objectif

Tester automatiquement la sécurité de l'application **en fonctionnement** sur le staging, après chaque déploiement, pour détecter ce que l'analyse du code (SAST, SEC01) ne voit pas : configuration du serveur, en-têtes HTTP, réponses d'erreur, cookies, CORS.

## 2. Choix de l'outil

| Critère | OWASP ZAP 2.16.1 |
|---|---|
| Statut | outil DAST de référence de l'OWASP, open source (Apache 2.0), gratuit |
| Mode utilisé | baseline : exploration (spider) puis analyse passive des réponses, sans attaque |
| Risque pour le staging | aucun : pas d'injection, pas de modification de données |
| Automatisation | script `zap-baseline.py`, codes de sortie exploitables, fichier de règles |

| | SAST (SEC01) | DAST (SEC05) |
|---|---|---|
| Outil | SonarQube Cloud | OWASP ZAP |
| Analyse | code source | application déployée |
| Déclenchement | chaque Pull Request (GitHub Actions) | chaque déploiement (Argo CD) |
| Blocage | quality gate | règles FAIL |

## 3. Architecture

- Dépôt `secdevops-deploiement`, branche `main` (suivie par Argo CD).
- `staging/zap-baseline.yaml` : Job Kubernetes exécuté par Argo CD après chaque synchronisation (hook `PostSync`, politique `BeforeHookCreation`).
- `staging/zap-rules.yaml` : ConfigMap `zap-regles` contenant le fichier de règles ZAP.
- Cible : `http://frontend:8080`, point d'entrée unique de l'application (l'ingress envoie `/` vers le frontend, qui relaie l'API). Le scan s'exécute dans le cluster : le staging n'est pas exposé sur Internet.
- Paramètres : exploration limitée à 3 minutes (`-m 3`), avertissements non bloquants (`-I`), rapport complet affiché dans les journaux du Job.

## 4. Règles

| Règle ZAP | Action | Raison |
|---|---|---|
| 10062 PII Disclosure | FAIL | aucune donnée personnelle ne doit apparaître dans une réponse (ENF05, loi 09-08) |
| 10023 Debug Error Messages | FAIL | pas de message technique exposé à l'utilisateur |
| 90022 Application Error Disclosure | FAIL | pas de trace d'erreur interne |
| 10098 Cross-Domain Misconfiguration | FAIL | CORS strictement limité (SEC06) |
| 10010 Cookie No HttpOnly Flag | FAIL | un cookie ne doit pas être lisible par JavaScript |
| toutes les autres | WARN | signalées, analysées, non bloquantes |

## 5. Durcissement du Job

Utilisateur non root (`runAsNonRoot`, UID 1000), aucune capacité Linux (`drop: ALL`), pas d'élévation de privilèges, profil seccomp `RuntimeDefault`, mémoire limitée à 2 Gi, durée maximale de 20 minutes, aucune nouvelle tentative (`backoffLimit: 0`).

## 6. Remise en état du staging (préalable)

Le scan nécessite un staging fonctionnel. Problèmes rencontrés et corrections :

| Problème | Cause | Correction |
|---|---|---|
| pods évincés, images supprimées | disque plein (DiskPressure) | disque de la VM porté de 50 à 80 Go (`growpart`, `resize2fs` à chaud) |
| téléchargements d'images interrompus | connexion lente, délai de 2 minutes | `runtime-request-timeout=30m` dans `/etc/rancher/k3s/config.yaml` |
| 56 pods en échec | conséquence de la panne | suppression des pods `Failed` uniquement |
| Argo CD `ComparisonError`, impossible de lire GitHub | le réseau bloque les DNS publics (8.8.8.8, 1.1.1.1) utilisés par CoreDNS | k3s configuré pour utiliser le DNS de la passerelle VMware (`resolv-conf`), valable sur tous les réseaux |

Résultat : 13 composants à `1/1`, Argo CD `Synced / Healthy`.

## 7. Vérification des en-têtes de sécurité (SEC06)

Avant le scan, les en-têtes ajoutés par SEC06 ont été vérifiés sur le staging déployé : `Content-Security-Policy`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`. L'en-tête `Server` n'indique pas de version.

## 8. Résultats

| Scan | Contexte | FAIL | WARN | INFO | PASS |
|---|---|---|---|---|---|
| 1 | premier scan, règles initiales | 0 | 3 | 0 | 55 |
| 2 | ZAP connecté à Internet (règles mises à jour au démarrage) | 0 | 4 | 1 | 62 |
| 3 | référence, option `-silent` (reproductible) | 0 | 1 | 1 | 56 |

Résumé du risque (scan de référence) : 0 High, 1 Medium, 0 Low.

Classement des alertes :

| Alerte | Niveau | Décision | Justification |
|---|---|---|---|
| 10055 CSP: style-src unsafe-inline | Medium | risque accepté, gardé en WARN | Angular injecte les styles des composants dans la page ; `script-src 'self'` reste strict, aucun script injecté ne peut s'exécuter. Amélioration : nonce CSP (backlog). |
| 10027 Suspicious Comments | Informational | faux positif, `OUTOFSCOPE` sur `main-*.js` | le motif « FROM » a été trouvé dans l'adresse `//www.w3.org/2000/svg` du code interne d'Angular, pas dans un commentaire |
| 10109 Modern Web Application | Informational | INFO | signale une application monopage : limite de l'exploration, pas une faille |
| 90004 Spectre, isolation insuffisante (scan 2) | Low | **corrigé** (PR #31) | ajout de `Cross-Origin-Opener-Policy` et `Cross-Origin-Resource-Policy: same-origin` ; pas de COEP, qui bloquerait les tuiles OpenStreetMap |
| 10049 Contenu stockable en cache (scan 2) | Informational | **corrigé** (PR #31) | `Cache-Control: no-cache` pour `index.html` et `ngsw.json`, via un `map` qui préserve l'héritage des en-têtes de sécurité |
| 10116 ZAP is Out of Date (scan 2) | Informational | sans objet | version de l'outil figée volontairement (reproductibilité) |

Les 5 règles bloquantes (FAIL) sont respectées : aucune fuite de données personnelles, aucun message d'erreur technique, CORS correct, aucun cookie sans HttpOnly. Le scan confirme aussi les en-têtes de SEC06 (CSP, X-Frame-Options, X-Content-Type-Options, version du serveur masquée).

Chaîne automatique vérifiée de bout en bout : merge de la PR #31, CI (tests, SAST, SCA, gitleaks, image), mise à jour du dépôt de déploiement, déploiement Argo CD du nouveau frontend, puis relance automatique du scan ZAP (`FAIL-NEW: 0`) et nouveaux en-têtes actifs sur le staging.

## 9. Limites et améliorations

- **Exploration limitée** : application monopage Angular, le robot classique voit peu d'URL. Amélioration : AJAX spider (`-j`), au prix d'un scan plus long et plus gourmand en mémoire.
- **Mode baseline** : analyse passive. Les API ne sont pas attaquées activement. Amélioration : scan API (`zap-api-scan.py`) sur un environnement dédié, à partir d'une définition OpenAPI.
- **Règles figées par la version de l'image** (`-silent`) : mise à jour en changeant la version de l'image, par une PR.
- **Nonce CSP** pour retirer `'unsafe-inline'` de `style-src` : en backlog.
- **Effet d'un FAIL** : la synchronisation Argo CD est marquée en échec, mais le déploiement n'est pas annulé automatiquement. Un rollback se fait par Git (revert).
- **Connexion lente** : l'image ZAP (1,1 Go) a été téléchargée par une boucle de relance automatique ; une fois présente sur le nœud, le scan ne dépend plus d'Internet.

## 10. Preuves (captures)

`captures/SEC05/` : staging réparé, PR #1 (Job et règles), Argo CD Synced, premier scan, scan de référence, scan lancé automatiquement par Argo CD, test local des en-têtes nginx, PR #31, chaîne complète merge → déploiement → DAST, hook visible dans Argo CD.
