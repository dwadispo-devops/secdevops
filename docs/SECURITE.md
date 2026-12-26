# DwaDispo – Sécurité DevSecOps

## Politique d'accès

| Fonctionnalité | Accès |
| --- | --- |
| Consultation des pharmacies | Public |
| Pharmacies de garde | Public |
| Recherche de médicaments | Public, lecture seule |
| Scan d'ordonnance | Patient authentifié |
| Historique des ordonnances | Patient authentifié |
| Création d'une demande | Patient authentifié |
| Suivi des demandes | Patient authentifié, propriétaire uniquement |
| Gestion des pharmacies et des gardes | Pharmacien authentifié |

Les accès sont contrôlés côté backend. Le masquage des routes Angular ne constitue pas une protection suffisante.

## Mesures de sécurité

- Authentification JWT entre les services et pour les clients.
- Contrôle des rôles Patient et Pharmacien côté backend.
- Vérification des autorisations côté backend.
- Protection des routes Angular avec des guards.
- Validation des données reçues par les API.
- Protection contre les abus et les requêtes excessives.
- Protection des données personnelles et des ordonnances (chiffrement AES-256 des images).
- HTTPS/TLS devant l'API Gateway avant tout déploiement public.

## Secrets — emplacement et gestion

Les secrets applicatifs **ne sont jamais stockés dans le dépôt ni dans GitHub Actions**.

| Secret | Emplacement en production |
| --- | --- |
| `JWT_SECRET` | Kubernetes Secret `dwadispo-secrets` |
| `GEMINI_API_KEY` | Kubernetes Secret `dwadispo-secrets` |
| `INTERNAL_API_TOKEN` | Kubernetes Secret `dwadispo-secrets` |
| `PRESCRIPTION_IMAGE_KEY` | Kubernetes Secret `dwadispo-secrets` |
| `DB_PASSWORD` / `MEDICATION_DB_PASSWORD` | Kubernetes Secret `dwadispo-secrets` |

Voir [docs/DO05_DEPLOIEMENT.md](DO05_DEPLOIEMENT.md) pour la gestion des secrets en production.

En développement local, copier `.env.example` en `.env` et renseigner les valeurs réelles.
Le fichier `.env` est ignoré par git (`.gitignore`). **Ne jamais le commiter.**

GitHub Actions ne contient que trois éléments liés au déploiement :
- `STAGING_APP_PRIVATE_KEY` — secret d'environnement staging (GitHub App, déploiement GitOps)
- `STAGING_APP_ID` — variable d'environnement staging
- `STAGING_DEPLOY_ENABLED` — variable de dépôt (activation du déploiement)

Elle contient aussi une variable de dépôt sans valeur sensible : `TRIVY_BLOQUANT`, qui active le
blocage du scan des images (voir « Scan des images (Trivy) »).

## Détection automatique des secrets (Gitleaks)

Le job `secrets` du workflow CI exécute [Gitleaks v8.30.1](https://github.com/gitleaks/gitleaks)
sur l'intégralité de l'historique git à chaque Pull Request et chaque push.

> **Attention :** sans protection de branche active (voir checklist propriétaire ci-dessous),
> le job `secrets` signale les fuites mais n'empêche pas la fusion d'une PR.

La configuration se trouve dans `.gitleaks.toml` (racine du dépôt) et couvre :

| Règle | Description |
| --- | --- |
| `dwadispo-gemini-api-key` | Clé API Google AI Studio |
| `dwadispo-jwt-secret` | Secret HMAC JWT |
| `dwadispo-internal-token` | Jeton interne inter-services |
| `dwadispo-prescription-key` | Clé AES-256 des images d'ordonnance |
| `dwadispo-jdbc-password` | Mot de passe dans une URL JDBC PostgreSQL |
| `dwadispo-shell-password-assign` | Affectation directe en shell / PowerShell |
| Règles Gitleaks par défaut | Generic API key, tokens courants, etc. |

Le rapport est publié en SARIF dans l'onglet **Security → Code scanning** de GitHub (uniquement
sur les branches et PR non issues d'un fork).

Les exceptions acceptées (clés de test factices, valeurs révoquées) sont documentées
dans `.gitleaksignore` avec leur justification. Toute nouvelle entrée doit être revue
et commentée par un autre membre de l'équipe.

## Procédure en cas de fuite détectée

1. **Révoquer d'abord** — contacter immédiatement le fournisseur (console Google Cloud,
   cluster Kubernetes) pour invalider la valeur exposée.
2. **Générer une nouvelle valeur** et la déployer (mise à jour du Kubernetes Secret,
   redémarrage des pods concernés).
3. **Mettre à jour** les variables de configuration nécessaires.
4. **Vérifier les logs** d'accès pour détecter toute utilisation non autorisée.
5. **Ajouter l'empreinte** dans `.gitleaksignore` avec un commentaire : règle, raison,
   date de révocation.
6. Évaluer seulement ensuite un nettoyage d'historique — sur un dépôt public, cela ne suffit
   jamais seul et n'est jamais la priorité.

**Rappel :** ne jamais inclure de mot de passe, de token ou de clé dans un README,
une documentation, un message de commit ou un commentaire de code.

## Scan des images (Trivy)

### Où et quand

Le job `package (<service>)` du workflow CI scanne chaque image (les 6 microservices et le
front) **avant toute publication sur GHCR**, sur les Pull Requests comme sur les pushes :

1. construction locale de l'image (`sec04/<service>:scan`, non publiée, même cache que la publication) ;
2. scan par [Trivy 0.77.0](https://github.com/aquasecurity/trivy) (image `aquasec/trivy:0.77.0`
   épinglée par digest), lancé sans privilège et sans socket Docker, sur une copie `docker save`
   de l'image ;
3. publication du rapport SARIF (catégorie `trivy-<service>`) ;
4. décision (voir ci-dessous) ;
5. construction finale et publication, uniquement sur un push vers `develop` ou `main`.

Les dépendances du code source restent du ressort de SEC02. Trivy vérifie ce qui est réellement
embarqué dans l'image : paquets du système de base et bibliothèques du `.jar`.

### Seuil

`--scanners vuln --severity CRITICAL --ignore-unfixed` : seules les vulnérabilités **CRITICAL
pour lesquelles un correctif existe** comptent (objectif O5 : 0 vulnérabilité critique non
traitée). Une CRITICAL sans correctif ne peut être traitée que par une exception documentée.

| Code retour de Trivy | Signification | Effet |
| --- | --- | --- |
| 0 | Aucune CRITICAL corrigeable | Publication |
| 2 | CRITICAL corrigeables trouvées | Dépend du mode (ci-dessous) |
| Autre (1…) | **Panne de l'outil** (base injoignable, délai dépassé…) | Job rouge « Trivy en panne », toujours |

### Mode non bloquant et passage en bloquant

Le mode dépend de la variable de dépôt `TRIVY_BLOQUANT` (Settings → Secrets and variables →
Actions → Variables) :

- absente ou différente de `true` : **mode non bloquant**. Le scan s'exécute, la liste apparaît dans le
  journal et dans le résumé du job, avec l'avertissement « Trivy en mode non bloquant », et l'image
  est publiée ;
- `true` : une CRITICAL corrigeable fait échouer `package (<service>)`, donc `CI (résultat)`,
  et empêche la publication et le déploiement staging.

**Condition de passage en bloquant** : toutes les CRITICAL du tableau ci-dessous sont corrigées, et
un run complet sur `develop` montre 0 CRITICAL pour les 7 images. Le propriétaire passe alors
`TRIVY_BLOQUANT` à `true`.

### CRITICAL restantes (état au 2026-12-15)

Tableau généré automatiquement depuis les rapports JSON de Trivy 0.77.0 (scans locaux avec
`--severity CRITICAL --ignore-unfixed`). Pour les services Java, les images sont construites depuis
`develop` (`20167a4`) ; pour le front, depuis l'image corrigée sur `nginx-unprivileged:1.31-alpine`.
La colonne « Corrigée » liste les versions corrigées de chaque CVE, branche par branche.

| Image | CRITICAL | Paquet | Installée | Corrigée | Origine | CVE |
|---|---|---|---|---|---|---|
| eureka-server | 4 | org.apache.tomcat.embed:tomcat-embed-core | 11.0.24 | 11.0.25, 10.1.58, 9.0.121 / 11.0.25, 10.1.59, 9.0.121 | dépendance applicative (jar) | CVE-2026-65182, CVE-2026-65637, CVE-2026-65905, CVE-2026-68525 |
| eureka-server | 1 | org.freemarker:freemarker | 2.3.34 | 2.3.35 | dépendance applicative (jar) | CVE-2026-84939 |
| api-gateway | 4 | org.apache.tomcat.embed:tomcat-embed-core | 11.0.24 | 11.0.25, 10.1.58, 9.0.121 / 11.0.25, 10.1.59, 9.0.121 | dépendance applicative (jar) | CVE-2026-65182, CVE-2026-65637, CVE-2026-65905, CVE-2026-68525 |
| auth-service | 4 | org.apache.tomcat.embed:tomcat-embed-core | 11.0.24 | 11.0.25, 10.1.58, 9.0.121 / 11.0.25, 10.1.59, 9.0.121 | dépendance applicative (jar) | CVE-2026-65182, CVE-2026-65637, CVE-2026-65905, CVE-2026-68525 |
| pharmacy-service | 4 | org.apache.tomcat.embed:tomcat-embed-core | 11.0.24 | 11.0.25, 10.1.58, 9.0.121 / 11.0.25, 10.1.59, 9.0.121 | dépendance applicative (jar) | CVE-2026-65182, CVE-2026-65637, CVE-2026-65905, CVE-2026-68525 |
| medication-service | 8 | org.apache.tomcat.embed:tomcat-embed-core | 10.1.30 | 11.0.3, 10.1.35, 9.0.99 / 9.0.118, 10.1.55, 11.0.22 / 11.0.23, 10.1.56, 9.0.119 / 11.0.25, 10.1.58, 9.0.121 | dépendance applicative (jar) | CVE-2025-24813, CVE-2026-41293, CVE-2026-43512, CVE-2026-43515, CVE-2026-55276, CVE-2026-65182, CVE-2026-65905, CVE-2026-68525 |
| medication-service | 1 | org.springframework:spring-webmvc | 6.1.13 | 7.0.9 | dépendance applicative (jar) | CVE-2026-47884 |
| prescription-service | 7 | org.apache.tomcat.embed:tomcat-embed-core | 10.1.48 | 9.0.118, 10.1.55, 11.0.22 / 11.0.23, 10.1.56, 9.0.119 / 11.0.25, 10.1.58, 9.0.121 | dépendance applicative (jar) | CVE-2026-41293, CVE-2026-43512, CVE-2026-43515, CVE-2026-55276, CVE-2026-65182, CVE-2026-65905, CVE-2026-68525 |
| prescription-service | 2 | org.bouncycastle:bcprov-jdk18on | 1.80 | 1.80.2, 1.81.1, 1.84 / 1.85 | dépendance applicative (jar) | CVE-2025-14813, CVE-2026-8763 |
| prescription-service | 2 | org.springframework:spring-webflux | 6.2.12 | 7.0.9 | dépendance applicative (jar) | CVE-2026-47890, CVE-2026-47892 |
| prescription-service | 2 | org.springframework:spring-webmvc | 6.2.12 | 7.0.9 | dépendance applicative (jar) | CVE-2026-47884, CVE-2026-47890 |
| frontend | 1 | brotli-libs | 1.2.0-r1 | 1.2.1-r0 | image de base (alpine) | CVE-2026-111497 |

Les CRITICAL des images Java viennent toutes des dépendances Spring Boot embarquées (Tomcat, Spring
Web, Bouncy Castle, FreeMarker), pas de l'image de base. Leur correction passe par une montée de
version Spring Boot, hors du périmètre de SEC04.

### Lire le rapport

- **Résumé du job** (onglet *Summary* du run) : un tableau par image (CVE, paquet, version
  installée, version corrigée).
- **Journal** de l'étape « Scan Trivy de l'image » : tableau complet de Trivy.
- **Security → Code scanning** : alertes SARIF filtrables par catégorie `trivy-<service>`. Elles ne
  sont pas publiées pour les PR issues d'un fork, et un échec de l'envoi ne bloque pas le job.

### Procédure d'exception

Il n'y a pas de `.trivyignore` aujourd'hui : toutes les CRITICAL actuelles ont un correctif, il faut
donc les corriger plutôt que les ignorer. Une exception n'est envisageable que pour une CRITICAL
**sans effet réel** sur l'image (composant non utilisé, faux positif). Elle passe par une PR relue
par un autre membre de l'équipe et ajoutant un fichier `.trivyignore` à la racine, au format suivant :

```text
# CVE-AAAA-NNNNN — image(s) : <service>
# Raison : <pourquoi elle est sans effet ici>
# Date de revue : AAAA-MM-JJ (au plus 3 mois)
# Relecteur : <nom>
CVE-AAAA-NNNNN
```

Le chemin du fichier doit alors être passé à Trivy (`--ignorefile`) dans le job `package`. Une
exception échue est supprimée ou renouvelée par une nouvelle PR.

### Reproduire en local

```bash
docker build -t sec04/<service>:scan ./<service>
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v trivy-cache:/root/.cache \
  aquasec/trivy:0.77.0 image --scanners vuln --severity CRITICAL --ignore-unfixed \
  --timeout 15m --exit-code 2 sec04/<service>:scan
echo $?   # 0 : rien à corriger ; 2 : CRITICAL corrigeables ; autre : panne
```

Le premier scan d'une image Java télécharge aussi la base Java de Trivy, ce qui peut prendre
plusieurs minutes.

## Hook pre-commit local (optionnel)

Le fichier `.pre-commit-config.yaml` à la racine du dépôt est **NON TESTÉ** — il requiert
l'installation préalable de [pre-commit](https://pre-commit.com) :

```bash
pip install pre-commit
pre-commit install
```

Une fois activé, Gitleaks scanera les fichiers modifiés avant chaque commit local.

## Checklist développeur (avant chaque PR vers develop)

- [ ] Aucun secret réel dans les fichiers modifiés (clés, mots de passe, tokens).
- [ ] `.env` absent de `git status` / `git diff --cached`.
- [ ] Toute valeur de test factice placée sous `src/test/` pour bénéficier de l'allowlist.
- [ ] Nouveaux services : fichier `.env.example` créé avec les placeholders requis.
- [ ] Le job `secrets` du CI est vert avant la fusion.
- [ ] Les jobs `package (<service>)` sont verts et le résumé Trivy n'ajoute aucune CRITICAL
      par rapport au tableau « CRITICAL restantes ».

## Checklist propriétaire du dépôt (réglages GitHub — à faire)

Ces réglages ne sont accessibles qu'au propriétaire de l'organisation. Ils ne sont pas encore actifs.

**Settings → Security :**
- [ ] Activer *Secret scanning* et *Push protection* (bloque les pushes contenant des secrets connus)
- [ ] Activer *Code scanning* (affichage des rapports SARIF dans Security → Code scanning)

**Settings → Actions → General :**
- [ ] `GITHUB_TOKEN` : lire et écrire → **lecture seule par défaut**
- [ ] Workflows des forks : exiger une approbation avant l'exécution

**Settings → Branches (règles pour `develop` et `main`) :**
- [ ] Exiger une Pull Request avec au moins une approbation
- [ ] Exiger que le check **CI (résultat)** soit vert avant la fusion
- [ ] Interdire les pushes directs (y compris pour les administrateurs)

**Settings → Secrets and variables → Actions → Variables :**
- [ ] Créer `TRIVY_BLOQUANT` = `true` une fois les CRITICAL restantes corrigées (voir « Scan des images (Trivy) »)

**Settings → Environments → staging :**
- [ ] Restreindre le déclenchement à la branche `develop`
- [ ] Reviewers optionnels selon les besoins de l'équipe

## Développement local

```bash
# Démarrer l'environnement
docker compose up --build -d

# Vérifier les conteneurs
docker compose ps

# Consulter les logs de l'API Gateway
docker compose logs -f api-gateway
```

Après fusion d'une Pull Request dans develop :

```bash
git switch develop
git pull origin develop
```

## HTTPS / TLS

HTTPS sera configuré devant l'API Gateway avant tout déploiement public.
Le développement local peut continuer sur localhost en HTTP.

## SEC06 — DEVOPS-54 : CORS, en-têtes, limitation et préparation HTTPS

### CORS centralisé sur la Gateway MVC

`api-gateway/src/main/java/com/dwadispo/api_gateway/CorsConfiguration.java` enregistre
un `CorsFilter` Servlet prioritaire, sans Spring Security et sans changer les JWT.
Toutes les routes sont couvertes, y compris les réponses d'erreur.

| Paramètre | Défaut | Utilisation |
| --- | --- | --- |
| `CORS_ALLOWED_ORIGINS` | vide | Liste d'origines exactes séparées par des virgules, sans chemin ni slash final |
| Profil Spring `dev` | inactif | Autorise `http://localhost:4200` si la variable n'est pas définie |
| `SPRING_PROFILES_ACTIVE` dans le Compose racine | `dev` pour la Gateway | Développement local uniquement |

Le profil par défaut refuse les requêtes interorigines ; les requêtes de même
origine et sans `Origin`, notamment les sondes, continuent normalement.
Les wildcards et l'origine `null` sont refusées au démarrage. Le profil `dev` ne doit
pas être activé en staging. N'autoriser localhost dans aucun autre environnement.
`http://127.0.0.1:4200` est une autre origine : l'ajouter explicitement seulement
si elle est utilisée en développement.

Méthodes autorisées : GET, POST, PUT, PATCH, DELETE, OPTIONS. En-têtes autorisés :
Authorization, Content-Type, Accept. Pas de cookies interorigines
(`allowCredentials=false`) ; Bearer inchangé. Les prévols autorisés sont traités
avant le routage, avec un cache de 600 secondes. `Retry-After` est exposé.
Le proxy Angular existant garde le parcours `/api` de même origine.

### En-têtes Nginx et CSP effective

`frontend/nginx.conf` conserve `nosniff`, `X-Frame-Options: DENY` et
`Referrer-Policy: strict-origin-when-cross-origin`, avec `always`.
`Permissions-Policy: geolocation=(self), camera=(), microphone=()` préserve la
recherche géographique ; aucune capture caméra n'est utilisée dans le parcours
d'upload actuel. Revoir cette politique avant d'ajouter une capture directe.

La **CSP est effective** (`Content-Security-Policy`), après validation navigateur
du bundle de production. La première étape Report-Only a détecté le script inline
de chargement des CSS critiques généré par Angular/Beasties :
`frontend/angular.json` désactive uniquement `optimization.styles.inlineCritical`.
Les scripts restent minifiés et servis depuis la même origine, sans `unsafe-inline`
ni `unsafe-eval`. Les feuilles CSS sont chargées normalement, sans ce script inline.
Elle prévoit les scripts locaux, styles Angular/Leaflet (styles inline tolérés),
tuiles HTTPS `*.tile.openstreetmap.org`, images `data:`/`blob:`, aperçus de fichiers
et workers locaux. Les objets embarqués sont interdits dans la politique proposée.
Les styles inline restent nécessaires pour Angular et Leaflet. Il n'y a pas de
collecteur de rapports : observer les violations dans la console du navigateur.
Le parcours PDF actuel affiche un libellé, pas un objet embarqué ; ne pas ajouter
`object-src` permissif pour un visualiseur inexistant. Toute nouvelle fonctionnalité
ou mise à jour Angular doit conserver les tests CSP avant livraison.

Nginx remplace les en-têtes équivalents des backends pour éviter les doublons,
sans supprimer une éventuelle CSP applicative imposée par un backend.
Il ne publie pas HSTS sur HTTP : cet en-tête appartient au routeur HTTPS Traefik
en staging, ou au proxy HTTPS local optionnel décrit ci-dessous.
Les sondes Kubernetes continuent de joindre directement les services ; le
healthcheck frontend reste un GET HTTP local sur `/`.

### Limitation des requêtes entrantes

Le Dockerfile copie `nginx.conf` comme template dans `/etc/nginx/templates/`.
L'entrypoint de l'image rend `/etc/nginx/conf.d/default.conf` au démarrage.
`NGINX_ENVSUBST_FILTER=^SEC06_` préserve les variables natives Nginx (`$host`, etc.).
Ne pas monter le template brut directement comme configuration finale.

| Variable frontend | Défaut | Sens |
| --- | --- | --- |
| `SEC06_API_RATE` | `10r/s` | Débit moyen par IP pour `/api/` |
| `SEC06_API_BURST` | `20` | Excédent instantané admis sans attente |
| `SEC06_AUTH_RATE` | `10r/m` | Débit supplémentaire sur tout `/api/auth/` |
| `SEC06_AUTH_BURST` | `5` | Burst supplémentaire authentification |
| `SEC06_RETRY_AFTER` | `6` | Secondes conseillées après un rejet Nginx |
| `SEC06_TRUSTED_PROXY` | `unix:` | Aucun proxy TCP approuvé par défaut |

Les valeurs sont de la configuration d'exploitation, jamais des entrées client.
Utiliser des débits Nginx valides et des bursts entiers strictement positifs.
Ajuster `SEC06_RETRY_AFTER` au délai de reconstitution du quota le plus strict
si les débits changent. L'authentification consomme aussi le quota API général.
Toutes les requêtes `/api/auth/` comptent, même `/me` : dimensionner le quota pour
les usages réels. Les OPTIONS sont exemptés ; statiques et sondes ne sont pas limités.

Les rejets Nginx renvoient HTTP 429, un corps JSON et `Retry-After`, avec les mêmes
en-têtes de sécurité. Une réponse 429 applicative conserve son propre Retry-After.
Le budget porte sur les requêtes, pas sur les connexions ou le volume des uploads.

**Confiance réseau :** par défaut, l'identité est celle du pair TCP. Un client ne
peut pas changer son quota avec `X-Forwarded-For` ou `X-Real-IP`.
Derrière Traefik, définir `SEC06_TRUSTED_PROXY` avec son IP ou un CIDR étroit et
contrôlé, jamais `0.0.0.0/0` ni un réseau partagé avec des clients non approuvés.
Restreindre également l'accès réseau à Nginx aux seuls proxies attendus.
Traefik doit nettoyer les en-têtes entrants et n'accepter les forwarded headers
que de ses propres proxies de confiance ; ne pas activer leur mode insecure.

Nginx reconstruit l'IP avec realip, remplace la chaîne XFF par l'IP retenue et
supprime les métadonnées Forwarded/port/préfixe fournies par le client.
Le schéma HTTPS n'est relayé que si realip a effectivement remplacé l'adresse
depuis un pair approuvé et que son `X-Forwarded-Proto` vaut exactement `https`.
Sinon, le schéma local HTTP est utilisé. Le Host reste le nom demandé : Traefik
doit limiter les noms d'hôte aux domaines applicatifs attendus.

Les compteurs sont partagés entre workers d'une instance Nginx, **pas entre
réplicas** : N instances peuvent admettre environ N fois le quota et un
redémarrage remet les compteurs à zéro. Les utilisateurs derrière un même NAT
partagent leur quota. Derrière un tunnel SSH, plusieurs utilisateurs peuvent
être vus comme localhost ; ne jamais leur permettre de choisir leur identité.

Le Compose racine conserve ses ports de développement et ne contient pas de
frontend : il n'acquiert donc pas automatiquement le rate limiting Nginx.
Le fichier complémentaire `docker-compose.sec06.yaml` active le mode local sécurisé
et supprime toutes les publications des services internes, sans modifier le Compose
de développement. Les ajouts SEC06 du Compose racine ont été revus : ils activent
uniquement le profil CORS `dev` de la Gateway et sa variable d'origines.
Avant exposition publique, supprimer/restrictre les publications directes de la
Gateway et des services. En staging, vérifier qu'aucun Ingress, NodePort ou autre
chemin ne les expose en contournant Nginx. Sinon, SEC06 n'est pas validée.

### HTTPS Traefik : préparation, staging non activé

Aucun dépôt `secdevops-deploiement` n'a été trouvé dans les emplacements locaux
inspectés. Aucun manifeste distant ni cluster n'a été modifié. Les étapes suivantes
sont à appliquer aux ressources existantes de ce dépôt après revue de leur contenu,
sans créer des noms de fichiers supposés :

1. Identifier la version Traefik, les entrypoints `web`/`websecure`, les CRD
   disponibles, l'Ingress du frontend et les restrictions réseau effectives.
2. Choisir le domaine HTTPS, configurer DNS et accès au port 443. Le staging actuel
   via `http://localhost:8088` nécessite un tunnel HTTPS et un nom correspondant au
   certificat ; le certificat Argo CD ne protège pas l'application.
3. Fournir un certificat reconnu avec renouvellement automatisé (ACME si possible,
   sinon autorité interne). Référencer le Secret TLS du même namespace dans
   `Ingress.spec.tls[].secretName`, avec le domaine dans `hosts`.
   Aucune clé privée ni certificat privé dans Git ; ne pas exporter leur contenu.
4. Attacher le routeur applicatif à `websecure` et activer TLS. Configurer la
   redirection de l'entrypoint `web` vers `websecure`, permanente, puis vérifier
   le statut réellement émis par cette version, le chemin et les paramètres.
   Si une Middleware RedirectScheme est utilisée, vérifier ses CRD et sa liaison
   au seul routeur HTTP. Ne pas rediriger les sondes internes.
5. Ajouter une Middleware Headers au seul routeur HTTPS : `stsSeconds: 300`
   initialement, `stsIncludeSubdomains: false`, `stsPreload: false`,
   `forceSTSHeader: false`. Augmenter la durée après validation ; un seul
   propriétaire HSTS, aucun HSTS ajouté dans le Nginx HTTP interne.
6. Définir le proxy de confiance Nginx décrit ci-dessus. Une fois l'accès Gateway
   limité à Nginx, activer `SERVER_FORWARD_HEADERS_STRATEGY=framework` sur la
   Gateway pour reconnaître le schéma HTTPS nettoyé. Ne pas l'activer sur une
   Gateway directement publique : Spring ferait confiance aux en-têtes entrants.
   Ce réglage permet au CORS de reconnaître l'origine HTTPS du site comme la même
   origine ; sinon configurer explicitement cette origine dans l'allowlist.
7. Garder HTTP sur les communications internes. Vérifier login, redirections,
   upload, géolocalisation, service worker et absence de contenu mixte.

### Validation reproductible et limites

Depuis `api-gateway`, avec un **JDK 21** et Maven Wrapper :

```powershell
.\mvnw.cmd -B test
```

Alternative Docker, depuis la racine, sans démarrer les autres services :

```powershell
docker run --rm --mount "type=bind,src=$($PWD.Path)/api-gateway,dst=/app" -w /app maven:3.9-eclipse-temurin-21 mvn -B --no-transfer-progress test
docker build -t dwadispo-frontend:sec06-local ./frontend
python scripts/test-sec06-nginx.py
```

Les tests Gateway couvrent prévol Bearer/JSON, origines refusées, méthodes et
en-têtes refusés, erreurs applicatives, santé, requêtes de même origine et profils
par défaut/dev. Le script Python n'appelle que des ports loopback : il crée un
backend factice, un réseau Docker dédié et des conteneurs temporaires, vérifie
`nginx -t`, en-têtes sans doublon, Bearer, quotas, 429, reprise, OPTIONS,
healthcheck et proxies approuvés/non approuvés. Il nettoie uniquement ses propres
conteneurs/réseau, sans suppression de volumes. Aucun service réel n'est requis.

Avant validation staging : tests TLS/HSTS/redirection et renouvellement sur le
staging autorisé, et parcours métier complets avec les véritables services.
Swagger n'est toujours pas relayé par le
Nginx frontend : utiliser son accès de développement existant à la Gateway ; toute
exposition supplémentaire en staging nécessite une décision et une CSP adaptée.
Les tests locaux avec backend factice ne prouvent pas les parcours métier complets.

Première validation locale du 12 décembre 2026 (avant le mode HTTPS ci-dessous) :

- Maven sous Docker/JDK 21 : **BUILD SUCCESS**, 13 tests, 0 échec, 0 erreur,
  0 ignoré. Surefire a toutefois émis une erreur de délai d'arrêt de sa JVM
  (`exit has elapsed 30 seconds`) avant de terminer avec le code 0 : anomalie
  d'arrêt à surveiller, non masquée et sans modification des délais de tests.
- Première tentative Maven native : échec avant les tests, car le JAVA_HOME
  local désigne un JRE sans `javac`. Aucun changement du Java de la machine.
- Construction complète de l'image frontend : réussie. Avertissements Angular
  de budgets SCSS/CommonJS ; Docker signale les noms `SEC06_AUTH_*` comme
  potentiellement sensibles, alors qu'ils ne contiennent que des quotas.
- Script Nginx final : réussi, y compris `nginx -t`, 429 backend avec
  Retry-After inchangé et transmission HTTPS uniquement depuis un proxy approuvé.
  Une première exécution du harnais avait échoué car Docker Desktop ne publiait
  pas les ports du réseau `--internal` ; corrigé par un bridge dédié, toujours
  avec publication exclusivement loopback et sans requête externe.
- `docker compose config --no-interpolate --quiet` et `git diff --check` : réussis.
- Non exécutés : parcours navigateur complets, TLS/HSTS/renouvellement et tests
  staging. HTTPS reste non activé ; CSP reste Report-Only.

### Mode HTTPS local optionnel — suite de SEC06

`docker-compose.sec06.yaml` se combine au Compose racine avec le projet dédié
`dwadispo-sec06` ; nécessite Docker Compose **2.24.4 ou supérieur** pour `!reset`.
Le vieux binaire Python `docker-compose` n'est pas pris en charge. Le développement
habituel continue avec le seul `docker-compose.yaml`, sans TLS imposé sur ses ports.

Le mode sécurisé ajoute deux conteneurs : frontend Angular/Nginx et point d'entrée
HTTPS Nginx. Seul ce dernier publie `127.0.0.1:8088` (redirection HTTP 308) et
`127.0.0.1:8443` (HTTPS). Gateway, Eureka, services, bases, Mailpit et Kafka UI
n'ont aucun port hôte publié, y compris si le profil `outils` est utilisé.
Les sondes et communications internes HTTP sont conservées. SEC06 préfixe les noms
de conteneurs par `sec06-` et déclare quatre volumes dédiés nommés
`dwadispo-sec06-*-db-data`. Le projet Compose et ces noms isolent conteneurs et
données du projet habituel, même si les deux modes tournent en parallèle.

Utiliser **https://dwadispo.localhost:8443**. Chrome/Edge résolvent les noms
`*.localhost` vers la boucle locale ; si nécessaire, ajouter une entrée hosts
`127.0.0.1 dwadispo.localhost`. Le nom dédié évite d'imposer HSTS aux autres
applications utilisant `localhost`. La redirection utilise une autorité fixe et
préserve chemin et paramètres, sans faire confiance au Host reçu.

Le proxy local (`infra/sec06/https-entrypoint.conf`) active TLS 1.2/1.3 et HSTS
`max-age=300`, sans `includeSubDomains` ni preload, uniquement sur HTTPS, y compris
sur les erreurs. Une clé privée en lecture seule lui est montée ; le processus
maître local démarre comme root pour lire une clé propriétaire seul, avec workers
Nginx non privilégiés. Ce choix est limité à ce proxy de développement ; staging
conserve Traefik et ses Secrets TLS. La durée HSTS courte ne remplace pas la durée
plus longue à valider en staging. Avec un certificat auto-signé non approuvé,
le navigateur peut ignorer HSTS : sa mémorisation nécessite une chaîne reconnue.

Créer les certificats **hors du dépôt** avec OpenSSL (celui de Git for Windows
est détecté automatiquement) :

```powershell
python scripts/sec06-dev-certificate.py
$env:SEC06_TLS_DIR = "$env:LOCALAPPDATA/DwaDispo/sec06-dev-tls"
docker compose -p dwadispo-sec06 -f docker-compose.yaml -f docker-compose.sec06.yaml up -d --build
```

Sur Linux, le répertoire par défaut est `~/.local/share/DwaDispo/sec06-dev-tls` ;
exporter `SEC06_TLS_DIR` avec ce chemin absolu avant Compose. Le script crée une
clé RSA 3072, un certificat auto-signé SHA-256 valable 14 jours, avec SAN
`dwadispo.localhost`, `localhost`, `127.0.0.1` et `::1`. Il refuse toute destination
dans ce dépôt et tout écrasement ; permissions privées (ACL propriétaire Windows,
répertoire 700/clé 600 sur POSIX). Aucun magasin de confiance système n'est modifié.
Pour renouveler, utiliser `--directory` vers un nouveau répertoire hors Git,
mettre à jour `SEC06_TLS_DIR`, puis recréer seulement `https-entrypoint` et
`frontend` (le hostname du proxy approuvé est résolu au démarrage de Nginx).
Ne jamais monter une clé de staging ni importer ce certificat comme autorité générale.

Le certificat n'est pas reconnu automatiquement par le navigateur. Pour un usage
interactif, approuver uniquement ce certificat de développement selon la politique
de la machine ; aucun script ne contourne TLS pour les utilisateurs. La validation
Python vérifie certificat et SAN avec le certificat public explicitement chargé.
Le harnais Chrome ignore uniquement les erreurs de certificat de son contexte
éphémère de test ; cela ne prouve pas la mémorisation HSTS dans un profil utilisateur.

La Gateway utilise le profil `default`, une allowlist CORS vide et
`SERVER_FORWARD_HEADERS_STRATEGY=framework`, uniquement derrière le frontend sans
port public. Nginx conserve Host et port, afin que l'origine HTTPS soit reconnue
comme la même origine. Le frontend approuve seulement le hostname du proxy local,
sur un réseau d'entrée partagé exclusivement avec lui. Celui-ci remplace XFF/XFP
et supprime les autres métadonnées entrantes. Les quotas restent ceux du frontend,
avec les limitations NAT et multiréplicas déjà décrites. La limite de corps de 6 MiB
sur les deux proxies préserve le contrat d'upload 5 MiB plus multipart.

Le mode sécurisé ne réutilise aucun `container_name` ni volume du Compose habituel.
Les deux modes peuvent coexister ; les ports habituels restent publiés et leurs
bases ne sont pas recréées. Pour revenir au développement, arrêter uniquement le
projet SEC06 (sans `-v`), puis démarrer le Compose habituel si nécessaire :

```powershell
docker compose -p dwadispo-sec06 -f docker-compose.yaml -f docker-compose.sec06.yaml stop
docker compose -f docker-compose.yaml up -d
```

### Validation locale HTTPS/CSP

Après construction de `dwadispo-frontend:sec06-local`, lancer :

```powershell
python scripts/test-sec06-nginx.py
python -u scripts/test-sec06-https.py
```

Le second harnais nécessite Node, Chrome et `playwright-core` (fourni par les
dépendances Playwright du frontend après installation). Si ces outils sont déjà
installés ailleurs, définir `SEC06_PLAYWRIGHT_MODULE` sur le chemin du module et
`SEC06_CHROME` sur l'exécutable du navigateur. Il n'installe aucune dépendance dans
le projet et ne modifie aucun navigateur utilisateur. Il utilise exclusivement
des conteneurs/réseaux jetables et les ports loopback 8088/8443, qui doivent être
libres ; il ne démarre ni ne recrée les services existants et ne supprime aucun volume.

Il vérifie la fusion Compose sans lire les secrets locaux, `nginx -t`, certificat,
SAN, redirection, HSTS sur succès/401/429, transmission Host/port/HTTPS, identité
réseau non falsifiable, quotas, OPTIONS, santé et upload supérieur à 1 MiB.
Chrome charge le vrai bundle optimisé et teste navigation Angular, carte Leaflet,
géolocalisation autorisée avec GPS émulé, aperçu blob, consentement/upload Bearer,
sélection PDF et absence de violations CSP ; un script inline bénin est ensuite
ajouté pour vérifier son blocage effectif. API et tuiles OpenStreetMap sont simulées,
toute autre destination est bloquée : aucun appel externe n'est nécessaire.

Limite observée dans la page carte existante : les champs ordinaires modifiés dans
le callback GPS ne provoquent pas seuls un rafraîchissement Angular sans Zone.js.
Le test vérifie la position native puis utilise un clic de filtre normal pour
afficher les coordonnées déjà reçues. Ce comportement métier est conservé hors
du périmètre SEC06 ; la permission et la politique de géolocalisation sont vérifiées.
Le service worker est bloqué dans ce contexte pour éviter qu'un cache contourne
les fixtures ; son fonctionnement complet et Swagger restent à valider séparément.

Résultats de cette seconde validation locale :

- Image frontend reconstruite après les changements Angular/Nginx : succès,
  avertissements CommonJS Leaflet/QRCode et noms de quotas Docker déjà documentés.
- `scripts/test-sec06-nginx.py` relancé car Nginx a changé : succès, CSP effective,
  absence de doublons, quotas, OPTIONS, healthcheck et proxies de confiance.
- `scripts/test-sec06-https.py` : succès (fusion Compose, syntaxe Nginx, TLS vérifié,
  308, HSTS sur 200/401/429, upload de 2 MiB, quotas et contrôles navigateur).
- Échecs intermédiaires conservés dans le diagnostic : un burst HTTPS séquentiel
  était trop lent et laissait le quota se reconstituer (test corrigé en burst
  concurrent) ; le premier parcours attendait un rafraîchissement GPS sans
  interaction ; le menu Ordonnances devait être ouvert avant son lien ; la CSP
  Report-Only a ensuite détecté le script critique Angular, supprimé via l'option
  de build ciblée. Aucun assouplissement de `script-src` n'a été ajouté.
- Aucun test Maven relancé : fichiers Gateway et tests Java inchangés depuis les
  13 tests réussis précédemment. Aucun JWT, SQL, workflow ni volume modifié.
- Staging HTTPS/HSTS toujours **non activé**, dépôt GitOps toujours inaccessible.
  Les vrais services métier, le renouvellement TLS opérationnel, le service worker
  et la mémorisation HSTS avec certificat approuvé restent hors de ces tests isolés.

## Validation finale SEC06 - DEVOPS-54

- Tests Maven : 13/13 reussis.
- Build Angular et Docker : reussi.
- Login HTTPS : HTTP 200.
- JWT sur route protegee : HTTP 200.
- CORS : origine legitime acceptee, origine externe refusee (403).
- En-tetes de securite : verifies.
- Rate limiting : tests isoles reussis.
- Frontend HTTPS : affichage manuel confirme.

### Limites de validation

- Certificat local non reconnu par le navigateur.
- Playwright absent : test navigateur automatise non execute.
- Validation navigateur manuelle partielle.
- Redirection 308 configuree pour le port standard 8443, et non le port temporaire 18443.
- Validation staging Traefik non realisee.
