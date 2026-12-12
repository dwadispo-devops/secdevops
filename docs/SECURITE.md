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
