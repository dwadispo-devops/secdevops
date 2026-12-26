# OPS03 — Alertes avec Prometheus et Alertmanager

Ticket : DEVOPS-93 · Sprint 7 · Responsable : Fatima Ezzahra ENNASSIRI

## 1. Objectif

Passer d'une surveillance passive (regarder Grafana) à une surveillance active : le système détecte lui-même les problèmes et déclenche une alerte, même quand personne ne regarde. Les règles s'appuient sur les incidents réellement vécus pendant le projet (disque plein, CPU saturé).

## 2. Les 8 règles

Fichier `staging/alertes.yaml` (ressource `PrometheusRule` `dwadispo-alertes`), déployé par Argo CD et chargé automatiquement par Prometheus.

| Alerte | Condition | Délai | Gravité | Origine |
|---|---|---|---|---|
| DwaDispoComposantIndisponible | un Deployment n'a plus de pod prêt | 2 min | critical | disponibilité |
| DwaDispoBaseIndisponible | une base de données n'est plus prête | 2 min | critical | disponibilité |
| DwaDispoMetriquesInjoignables | Prometheus ne lit plus un service | 5 min | warning | supervision |
| DwaDispoErreurs5xx | plus de 5 % d'erreurs 5xx sur un service | 5 min | critical | qualité de service |
| DwaDispoRedemarragesEnBoucle | plus de 3 redémarrages en 15 min | 1 min | warning | stabilité |
| VMDisquePresquePlein | disque de la VM au-dessus de 80 % | 10 min | warning | panne du staging (disque plein) |
| VMCpuSature | CPU de la VM au-dessus de 90 % | 5 min | warning | incident medication-db (CPU à 95,7 %) |
| VMMemoireSaturee | mémoire de la VM au-dessus de 90 % | 5 min | warning | capacité |

Le délai (`for`) évite les fausses alertes : seul un problème qui dure déclenche l'alerte. Le trafic de supervision (`/actuator`) est exclu du calcul des erreurs 5xx.

## 3. Tests unitaires des alertes

Fichier `tests/alertes/tests.yaml` : 8 scénarios `promtool`, un par règle, avec des séries de données fictives (par exemple : mailpit passe à 0 pod à la 2e minute, l'alerte doit être active à la 5e minute avec exactement ces étiquettes et ce message). Résultat : `SUCCESS: 8 rules found` et `SUCCESS` pour les 8 tests.

## 4. CI du dépôt de déploiement

Le dépôt `secdevops-deploiement` n'avait pas de CI. Ajout de `.github/workflows/ci.yml` (GitHub Actions), déclenché à chaque PR et à chaque push sur `main` (y compris les commits du bot de promotion) :

| Job | Outil | Contrôle |
|---|---|---|
| tests des alertes | promtool (image officielle Prometheus v3.17.0, même version que le cluster) | syntaxe des règles et 8 tests unitaires |
| validation des manifestes | kubeconform v0.6.7 | conformité de tous les manifestes du staging aux schémas Kubernetes |
| CI déploiement (résultat) | — | synthèse en une seule coche |

Chaque dépôt a ainsi sa CI adaptée : le code (`secdevops`) et la configuration (`secdevops-deploiement`). Une erreur de syntaxe YAML dans le workflow lui-même a été détectée au premier essai et corrigée (commande `yq` réécrite en bloc YAML).

## 5. Test de bout en bout

Méthode « fenêtre de maintenance » : synchronisation automatique d'Argo CD suspendue (sinon le `selfHeal` redémarre le composant en quelques secondes), arrêt volontaire de Mailpit (composant non critique), puis rétablissement de la configuration d'Argo CD depuis Git (`kubectl apply -f argocd/staging.yaml`).

| Heure | Événement |
|---|---|
| 19:50:00 | Mailpit arrêté |
| 19:50:34 | alerte `DwaDispoComposantIndisponible` en `pending` |
| 19:52:35 | alerte en `firing`, reçue par Alertmanager (critical, « Composant mailpit indisponible ») |
| 19:52:37 | synchronisation rétablie : Argo CD remet Mailpit en route en 2 secondes |

Le test valide la détection (Prometheus), le déclenchement (Alertmanager) et l'auto-réparation (Argo CD, `selfHeal`).

## 6. Limites et suite

- Les alertes arrivent dans Alertmanager mais ne sont pas encore envoyées à l'équipe : c'est l'objet d'OPS04 (notifications).
- Pas encore d'alerte basée sur les journaux (Loki) : amélioration possible.
- Les règles fournies par défaut par kube-prometheus-stack restent actives en complément (règles Kubernetes génériques, en anglais).
- La branche `main` du dépôt de déploiement n'exige pas encore la CI verte : le bot de promotion y écrit directement. Amélioration : règle de protection avec exception pour le bot.

## 7. Preuves

`captures/OPS03/` : tests promtool, CI du dépôt de déploiement verte, 8 règles chargées dans Prometheus, test de bout en bout.
