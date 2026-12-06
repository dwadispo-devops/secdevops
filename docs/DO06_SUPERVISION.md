# DO06 — Health checks et supervision (Spring Boot Actuator)

> **Jira :** DEVOPS-47 · **Exigence :** ENF11 — *Chaque service expose un point de contrôle de santé (health check)*

## Ce qui est en place

| Service | Port | Santé | Prêt si… |
|---|---|---|---|
| eureka-server | 8761 | `/actuator/health` | l'annuaire a démarré |
| api-gateway | 8080 | `/actuator/health` | la Gateway a démarré |
| auth-service | 8081 | `/actuator/health` | + base `authdb` joignable |
| pharmacy-service | 8082 | `/actuator/health` | + base `pharmacydb` joignable |
| medication-service | 8083 | `/actuator/health` | + base `medication_db` joignable |
| prescription-service | 8085 | `/actuator/health` | + base `prescriptiondb` joignable |

Chaque service expose les mêmes points, **sans jeton** :

| Point | Rôle | Réponse |
|---|---|---|
| `/actuator/health` | état global | `{"status":"UP"}` ou `{"status":"DOWN"}` (HTTP 503) |
| `/actuator/health/liveness` | le processus fonctionne (sinon : à redémarrer) | `UP` / `DOWN` |
| `/actuator/health/readiness` | le service peut recevoir des requêtes (base de données comprise) | `UP` / `OUT_OF_SERVICE` |
| `/actuator/info` | nom, description et version du service | `{"app":{"name":…,"version":…}}` |

## Supervision

1. **docker compose** — chaque microservice a un `healthcheck` qui appelle `/actuator/health/readiness`.
   `docker compose ps` affiche `(healthy)` / `(unhealthy)`, et l'ordre de démarrage en tient compte
   (`depends_on … condition: service_healthy`) : la Gateway attend Eureka, prescription-service attend
   medication-service (catalogue du RAG, US07), les services attendent leur base et Kafka.
2. **Eureka** — `eureka.client.healthcheck.enabled=true` : Eureka publie l'état réel (UP / DOWN) de chaque
   instance, visible sur http://localhost:8761, et la Gateway (`lb://…`) n'envoie plus de requêtes à une
   instance en panne.
3. **Tableau de bord en ligne de commande** — `scripts/supervision.sh` (Linux / macOS / CI) et
   `scripts/supervision.ps1` (Windows) affichent l'état de tous les services ; code de sortie 1 si un
   service n'est pas prêt (utilisable après un déploiement, DO05).

```text
SERVICE                PORT   VIVANT          PRET            TEMPS ms   VERSION
eureka-server          8761   UP              UP              12         0.0.1-SNAPSHOT
api-gateway            8080   UP              UP              11         0.0.1-SNAPSHOT
medication-service     8083   UP              DOWN (503)      10         0.0.1-SNAPSHOT
...
Au moins un service n'est pas pret : voir 'docker compose ps' et 'docker compose logs <service>'.
```

## Choix de sécurité (DevSecOps)

- **Seuls `health` et `info` sont exposés.** `env`, `configprops`, `beans` et `heapdump` restent désactivés :
  ils peuvent révéler des secrets (mots de passe de base, `JWT_SECRET`, clé Gemini) ou des données en mémoire.
- **Aucun détail public** (`show-details: never`) : on voit UP / DOWN, jamais le nom de la base, l'espace
  disque ou les erreurs internes.
- Dans auth-service et pharmacy-service (Spring Security), seules les requêtes **GET** sur
  `/actuator/health/**` et `/actuator/info` sont ouvertes sans jeton ; le reste demande toujours un JWT.
- La Gateway ne route pas `/actuator/**` vers les services : la santé interne n'est pas publiée par le
  point d'entrée public.
- Les points `/actuator/**` restent exclus de la documentation Swagger (`springdoc.paths-to-exclude`).

## Tests

Chaque service a un test `HealthEndpointsTest` (lancé par la CI) qui vérifie que :
la santé est publique et sans détail, liveness et readiness répondent `UP` (readiness avec la base de test
réelle — H2 ou PostgreSQL Testcontainers), `info` donne le nom et la version, et `env`, `heapdump`,
`configprops`, `beans` ne sont pas accessibles.

Pour api-gateway, auth-service et pharmacy-service, le `application.properties` de test remplace celui de
l'application. Les réglages Actuator sont donc dans un fichier à part, `application-supervision.properties`,
importé (`spring.config.import`) à la fois par l'application et par les tests : les tests vérifient la vraie
configuration, sans copie.

## Vérifier à la main

```bash
docker compose up -d --build
docker compose ps                                  # colonne STATUS : (healthy)
curl http://localhost:8083/actuator/health/readiness
./scripts/supervision.sh
```

## Pistes pour la suite

- Métriques (Micrometer + Prometheus + Grafana) : exposer `/actuator/prometheus` **uniquement** sur un
  port de gestion interne (`management.server.port`) non publié, pour ne pas ouvrir les métriques à Internet.
- Utiliser `scripts/supervision.sh` comme dernière étape du déploiement sur le staging (DO05) :
  le pipeline échoue si un service ne passe pas `healthy`.
