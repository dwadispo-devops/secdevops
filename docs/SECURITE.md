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
- Protection des routes Angular avec des guards.
- Validation des données reçues par les API.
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

En développement local, copier `.env.example` en `.env` et renseigner les valeurs réelles.
Le fichier `.env` est ignoré par git (`.gitignore`). Ne jamais le commiter.

Les seuls secrets dans GitHub Actions sont `STAGING_APP_PRIVATE_KEY` et `STAGING_APP_ID`
(GitHub App pour le déploiement GitOps vers `secdevops-deploiement`), gérés par l'équipe infra.

## Détection automatique des secrets (Gitleaks)

Le job `secrets` du workflow CI exécute [Gitleaks v8.30.1](https://github.com/gitleaks/gitleaks)
sur l'intégralité de l'historique git à chaque Pull Request et chaque push.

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

Le rapport est publié en SARIF dans l'onglet **Security → Code scanning** de GitHub.

Les exceptions acceptées (clés de test factices, valeurs révoquées) sont documentées
dans `.gitleaksignore` avec leur justification.

## Procédure en cas de fuite détectée

1. **Ne pas paniquer, ne pas supprimer les commits** — la suppression ne suffit pas et masque la traçabilité.
2. **Révoquer immédiatement** la valeur compromise auprès du fournisseur (console Google Cloud, cluster K8s…).
3. **Générer une nouvelle valeur** et la déployer (mise à jour du Kubernetes Secret, redémarrage des pods).
4. **Ajouter l'empreinte** dans `.gitleaksignore` avec un commentaire : règle, raison, date de révocation.
5. **Ouvrir un incident** dans le backlog et documenter les actions prises.

## Hook pre-commit local (optionnel)

Pour scanner avant chaque commit, installer [pre-commit](https://pre-commit.com/) et créer
`.pre-commit-config.yaml` à la racine :

```yaml
repos:
  - repo: https://github.com/gitleaks/gitleaks
    rev: v8.30.1
    hooks:
      - id: gitleaks
        args: ["--config", ".gitleaks.toml", "--redact"]
```

Puis activer : `pre-commit install`.

## Checklist propriétaire (avant chaque PR vers develop)

- [ ] Aucun secret réel dans les fichiers modifiés (clés, mots de passe, tokens).
- [ ] `.env` absent de `git status` / `git diff --cached`.
- [ ] Toute valeur de test factice placée sous `src/test/` pour bénéficier de l'allowlist.
- [ ] Nouveaux services : fichier `.env.example` créé avec les placeholders requis.
- [ ] Le job `secrets` du CI est vert avant la fusion.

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
