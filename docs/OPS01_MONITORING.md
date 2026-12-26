# OPS01 — Monitoring avec Prometheus et Grafana

Ticket : DEVOPS-91 · Sprint 7 · Responsable : Fatima Ezzahra ENNASSIRI

## 1. Objectif

Surveiller en continu DwaDispo (phase **Monitor** du cycle DevOps) : état des services, charge, erreurs, temps de réponse, mémoire, et ressources de la machine. Le cours le rappelle : le cycle DevOps est incomplet sans surveillance continue.

## 2. Outils

| Outil | Rôle |
|---|---|
| Micrometer (`micrometer-registry-prometheus`) | export des métriques de chaque service Spring Boot sur `/actuator/prometheus` |
| Prometheus | collecte toutes les 30 s et stockage des métriques (7 jours) |
| Prometheus Operator, `PodMonitor` | déclaration en YAML des cibles à surveiller |
| Grafana | tableaux de bord |
| node-exporter | métriques de la VM : CPU, mémoire, disque, réseau |
| kube-state-metrics | état des objets Kubernetes : pods, redémarrages |
| Alertmanager | envoi des alertes (utilisé par OPS03) |

Installation : chart Helm `kube-prometheus-stack` 96.8.1 (version figée), standard de l'industrie pour Kubernetes. Tous les outils sont open source et gratuits.

## 3. Architecture (GitOps)

- `argocd/monitoring.yaml` : seconde application Argo CD (à côté de `dwadispo-staging`), namespace `monitoring`. Argo CD déploie à la fois l'application et sa supervision depuis Git.
- Réglages adaptés à la VM : rétention 7 jours / 4 Go, volume `local-path` de 6 Gi, limites mémoire sur chaque composant, composants internes de k3s (controller-manager, scheduler, proxy, etcd) désactivés car non exposés par k3s.
- `staging/podmonitor.yaml` : Prometheus lit `/actuator/prometheus` sur le port `http` des 6 services (étiquette `app`).
- `staging/grafana-dashboard-dwadispo.yaml` : tableau de bord versionné (dashboard as code), chargé automatiquement par le sidecar de Grafana (étiquette `grafana_dashboard: "1"`).
- Mot de passe administrateur de Grafana : secret `grafana-admin` créé dans le cluster, jamais dans Git.

## 4. Modifications des services (PR #35)

- Dépendance `micrometer-registry-prometheus` (scope runtime) dans les 6 services.
- `prometheus` ajouté à l'exposition Actuator (fichiers DO06 `application-supervision.properties`, ou `application.properties`).
- Étiquette `management.metrics.tags.application=${spring.application.name}` : une série par service dans Grafana.
- auth-service et pharmacy-service : `/actuator/prometheus` ajouté à la règle GET existante de Spring Security (avec `health` et `info`).

## 5. Sécurité

Les métriques ne sont lisibles que depuis le cluster. nginx ne relaie que `/api/` vers la gateway, et les routes de la gateway conservent le chemin complet (pas de `StripPrefix`). Test depuis l'extérieur (ingress) :

| Adresse | Code | Métriques |
|---|---|---|
| `/actuator/prometheus` | 200 (page Angular) | aucune |
| `/api/auth/actuator/prometheus` | 401 | aucune |
| `/api/pharmacies/actuator/prometheus` | 401 | aucune |
| `/api/medications/actuator/prometheus` | 404 | aucune |

Grafana et Prometheus ne sont pas exposés : accès par `kubectl port-forward` uniquement.

## 6. Tableau de bord « DwaDispo · Vue d'ensemble »

| Panneau | Indicateur |
|---|---|
| Services en ligne | nombre de services qui répondent (vert à 6, rouge en dessous de 5) |
| Requêtes / s | trafic total et par service |
| Taux d'erreur 5xx | total et par service (orange au-dessus de 1 %, rouge au-dessus de 5 %) |
| Temps de réponse moyen | par service, en ms |
| Mémoire Java (heap) | par service |
| CPU | par service |
| Redémarrages de pods | sur 1 h, et par conteneur |

Le trafic de supervision (`/actuator`) est exclu des statistiques de requêtes. Tableaux fournis en plus par le chart : Kubernetes (namespace, pods, nœud) et Node Exporter (VM).

## 7. Résultats

- 6 cibles sur 6 `up` dans Prometheus.
- 6 services en ligne, 0 % d'erreur 5xx, 0 redémarrage, temps de réponse moyen de 35 à 90 ms.
- VM : mémoire 58 %, disque 67 % (indicateur de la panne précédente, désormais surveillé).
- Mémoire Java en dents de scie : ramasse-miettes normal, pas de fuite.

## 8. Incidents et enseignements

- Téléchargements d'images interrompus (connexion lente) : remplacement des pods au-delà du délai Kubernetes de 10 minutes (`progressDeadlineSeconds`), synchronisation Argo CD arrêtée avant le frontend. Correction : relance des pods bloqués, puis nouvelle synchronisation. Situation à couvrir par une alerte (OPS03).
- Erreurs HTTP 429 de Maven Central pendant la construction des images : relance des jobs. Amélioration identifiée : cache Maven.

## 9. Suite

- OPS02 : journaux centralisés (Loki) dans le même Grafana.
- OPS03 : alertes (service arrêté, erreurs 5xx, disque au-dessus de 80 %, redémarrages en boucle).
- OPS06 : indicateurs DORA.

## 10. Preuves

`captures/OPS01/` : deux applications Argo CD, monitoring installé, tableaux Grafana (VM, namespace), 6 cibles `up`, Argo CD synchronisé, tableau de bord DwaDispo, test de non-exposition.
