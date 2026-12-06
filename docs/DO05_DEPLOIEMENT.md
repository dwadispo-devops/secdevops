# DO05 — Déploiement GitOps automatique sur le staging

> **Jira :** DEVOPS-46 · **Exigences :** O6 (« automatique sur staging »), ENF10

Chaque merge dans `develop` est testé, empaqueté, puis déployé automatiquement sur le staging, sans aucune commande manuelle.

## Architecture

```text
 GitHub (cloud)                                                  VM de staging (k3s)
 ─────────────────────────────────────────────                   ───────────────────────────────────────
 merge dans develop
   → CI : tests, couverture, gitleaks
   → package : 7 images publiées sur GHCR (tag = sha du commit)
   → deploy : un bot écrit le sha dans
     secdevops-deploiement/staging/kustomization.yaml  ◄── lu toutes les 3 min ── Argo CD
                                                                     → applique les manifestes (vagues)
                                                                     → Kubernetes remplace les pods un par un
                                                                     → hook PostSync : import du catalogue CNOPS
```

C'est une approche **GitOps (pull)** : la VM va chercher l'état voulu dans Git. GitHub n'a jamais besoin de joindre la VM, et aucun port n'est ouvert.

## Outils

| Rôle | Outil |
|---|---|
| Pipeline CI/CD | GitHub Actions (`.github/workflows/ci.yml` : test → package → deploy) |
| Images | Docker multi-étapes ; frontend servi par Nginx non privilégié (uid 101) |
| Registre | GitHub Container Registry (GHCR), images privées |
| Identité de la CI pour la promotion | GitHub App `dwadispo-promotion-staging` (jeton valable 1 h, limité au dépôt de déploiement) |
| Orchestration | Kubernetes, distribution k3s (certifiée CNCF) |
| Déploiement GitOps | Argo CD (synchronisation automatique, `prune`, `selfHeal`) |
| Description de l'environnement | Kustomize, dans le dépôt `dwadispo-devops/secdevops-deploiement` |
| Entrée HTTP | Traefik (Ingress fourni par k3s) |

## Le pipeline

| Job | Sur une PR | Sur un push dans `develop` |
|---|---|---|
| `test (…)`, `frontend`, `scan des secrets` | ✅ | ✅ |
| `package (…)` × 7 | construit les images, sans les publier | construit et **publie** sur GHCR (`:<sha>` et `:develop`) |
| `deploy (staging)` | ignoré | écrit le sha dans le dépôt de déploiement (environnement GitHub `staging`, limité à `develop`) |

Le déploiement peut être coupé sans toucher au code : variable de dépôt `STAGING_DEPLOY_ENABLED` (`true` / `false`).

`develop` va en staging ; `main` reçoit seulement une version validée en staging. Un push sur `main` publie les images (`:latest`), sans déploiement (pas d'environnement de production).

## Le staging (dépôt `secdevops-deploiement`)

| Élément | Choix |
|---|---|
| Bases PostgreSQL (×4) | StatefulSets avec volume persistant de 2 Gi : les données survivent aux redémarrages et aux déploiements |
| Ordre de démarrage | vagues Argo CD : `-1` bases, Kafka, Mailpit, Eureka → `0` services Java → `1` frontend et Ingress |
| Santé | sondes Kubernetes sur `/actuator/health/liveness` et `/readiness` (DO06) |
| Mise à jour | progressive (`maxSurge: 1`, `maxUnavailable: 0`) : l'ancien pod sert jusqu'à ce que le nouveau soit prêt |
| Mémoire | limites par conteneur (768 Mi pour les services Java, `MaxRAMPercentage=75`) |
| Catalogue CNOPS | Job `medication-import` (hook `PostSync`), même image que medication-service, relancé après chaque déploiement (import idempotent) |
| Sécurité des pods | Pod Security `baseline` imposé, capacités Linux supprimées, pas d'élévation de privilèges, seccomp, jeton de compte de service non monté |
| Exposition | seul le site est exposé (Traefik, port 80 de la VM) ; bases, Kafka et services restent internes |

## Secrets

Aucun secret dans Git. Ils sont créés une fois sur le cluster, dans le namespace `dwadispo-staging` :

| Secret | Contenu | Origine |
|---|---|---|
| `dwadispo-secrets` | `db-user`, `db-password`, `jwt-secret`, `internal-api-token`, `prescription-image-key`, `gemini-api-key` (facultatif) | générés avec `openssl rand` ; sauvegarde sur la VM dans `~/.config/dwadispo/staging-secrets.env` (`chmod 600`) |
| `ghcr-pull` | identifiant de lecture des images privées | jeton GitHub « classic » limité à `read:packages`, avec date d'expiration |

Côté GitHub (dépôt `secdevops`) : environnement `staging` limité à `develop`, avec `STAGING_APP_PRIVATE_KEY` (secret) et `STAGING_APP_ID` (variable).

## Exploitation

### Accéder au staging depuis Windows

Dans `C:\Users\<vous>\.ssh\config`, bloc de la VM :

```text
    LocalForward 8088 localhost:80
    LocalForward 8443 localhost:8443
```

| Adresse | Contenu |
|---|---|
| http://localhost:8088 | le site du staging |
| https://localhost:8443 | Argo CD (lancer d'abord `kubectl -n argocd port-forward svc/argocd-server 8443:443` sur la VM) |

### Basculer entre développement et staging

La VM fait tourner l'un ou l'autre (mémoire limitée). Les données de chaque environnement sont conservées.

```bash
sudo systemctl stop k3s && /usr/local/bin/k3s-killall.sh
cd ~/projets/secdevops && docker compose start
```

```bash
cd ~/projets/secdevops && docker compose stop
sudo systemctl start k3s
```

### Voir l'état

```bash
kubectl -n argocd get application dwadispo-staging
kubectl -n dwadispo-staging get pods
```

### Revenir à la version précédente (rollback)

```bash
cd secdevops-deploiement
git revert <commit "staging : secdevops xxxxxxx" fautif>
git push
```

Argo CD redéploie les images de la version précédente (elles restent sur GHCR). Les migrations Flyway ne reviennent pas en arrière : elles doivent rester compatibles avec la version précédente.

### Créer le premier administrateur

Aucun compte administrateur ne peut être créé depuis le site. Une seule fois par environnement :

1. créer un compte depuis le site, avec une adresse fictive ;
2. passer ce compte en `ADMIN` :

```bash
kubectl -n dwadispo-staging exec auth-db-0 -- sh -c 'psql -U "$POSTGRES_USER" -d authdb -c "update users set role = '"'"'ADMIN'"'"' where email = '"'"'<adresse>'"'"';"'
```

3. se déconnecter puis se reconnecter : le rôle est porté par le JWT.

### Nouvelle version qui ne s'affiche pas

Le frontend utilise un service worker Angular, qui garde l'ancienne version en cache. Fermer tous les onglets du site, ou tester en navigation privée.

## Limites et pistes

- Le staging et le développement partagent la même VM : en entreprise, le staging est un serveur dédié. Pour passer sur un serveur ou un cloud, installer k3s et Argo CD sur la machine et la pointer vers le même dépôt de déploiement : les manifestes et le pipeline ne changent pas.
- Pod Security `restricted` : nécessite un utilisateur numérique dans les Dockerfiles (`USER 10001`).
- En-têtes `Cache-Control: no-cache` sur `index.html` et `ngsw.json` dans `frontend/nginx.conf`, pour que les nouvelles versions s'affichent immédiatement.
- Production : un dossier `production/` dans le dépôt de déploiement, mis à jour par une PR approuvée (jamais automatiquement).
