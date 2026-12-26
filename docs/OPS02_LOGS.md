# OPS02 — Journaux centralisés avec Loki et Grafana Alloy

Ticket : DEVOPS-92 · Sprint 7 · Responsable : Fatima Ezzahra ENNASSIRI

## 1. Objectif

Centraliser les journaux de tous les composants de DwaDispo (phase **Feedback** du cycle DevOps) pour les consulter et les filtrer au même endroit que les métriques, et les conserver après le remplacement d'un pod. Avant OPS02, il fallait lire les journaux pod par pod (`kubectl logs`), et ils disparaissaient avec le pod.

## 2. Outils

| Outil | Version | Rôle |
|---|---|---|
| Loki | chart 7.7.0 (Loki 3.6) | stockage et recherche des journaux (LogQL) |
| Grafana Alloy | chart 1.17.0 (Alloy 1.23) | collecte des journaux des pods et envoi à Loki |
| Grafana | (OPS01) | consultation (Explore) et tableau de bord |

Choix d'Alloy plutôt que Promtail : Promtail est en fin de vie, Grafana Alloy est son successeur officiel. Tous les outils sont open source et gratuits.

## 3. Architecture (GitOps)

- `argocd/logging.yaml` : deux applications Argo CD (`logging-loki`, `logging-alloy`), namespace `monitoring`, en mode multi-source : chart officiel de Grafana + réglages versionnés dans notre dépôt (`logging/loki-values.yaml`, `logging/alloy-values.yaml`). Réglages testés localement avec `helm template` avant la PR.
- Loki en mode SingleBinary : un seul composant, stockage sur disque `local-path` de 5 Gi, rétention 7 jours (compacteur activé). Caches Memcached, MinIO, canary et passerelle désactivés (inadaptés à une seule VM).
- Alloy en DaemonSet : lecture des journaux par l'API Kubernetes (`loki.source.kubernetes`), sans accès aux fichiers de l'hôte ni privilèges. Namespaces collectés : `dwadispo-staging`, `argocd`, `monitoring`. Étiquettes ajoutées : `namespace`, `app`, `pod`, `container`.
- Loki déclaré comme source de données de Grafana dans `argocd/monitoring.yaml` (`additionalDataSources`), sans configuration manuelle.
- Limites mémoire : Loki 768 Mi, Alloy 256 Mi.

## 4. Résultats

- Journaux de 15 composants reçus : les 6 services, le frontend, les 4 bases de données, Kafka, Mailpit, et les Jobs `medication-import` et `zap-baseline`. Le rapport du scan DAST (SEC05) est désormais conservé 7 jours, au lieu de disparaître avec le Job.
- Recherche par service et par contenu dans Grafana Explore (LogQL), niveau de chaque ligne détecté automatiquement.
- Tableau de bord « DwaDispo » : deux panneaux ajoutés, lignes de niveau ERROR/FATAL par service et dernières lignes d'erreur. Métriques et journaux sur le même écran.

Exemple d'analyse : une recherche des mots « error » ou « exception » dans pharmacy-service renvoyait 116 lignes après un redémarrage. Lecture des messages : niveau INFO, reconnexion automatique des consommateurs Kafka (« NOT_COORDINATOR… Rediscovery will be attempted »), aucune vraie erreur. Enseignement : filtrer sur le niveau (`ERROR`, en majuscules) et non sur le mot, pour éviter les faux positifs.

## 5. Conformité ENF05 (loi 09-08)

Contrôle des journaux de `dwadispo-staging` sur 24 h, par requêtes LogQL :

| Motif recherché | Lignes trouvées |
|---|---|
| jeton JWT (`eyJ…`) | 0 |
| mot de passe en clair (`password=`) | 0 |
| en-tête `Bearer` | 0 |
| adresse e-mail réelle (gmail, uca, yahoo, hotmail) | 0 |
| ordonnance liée à un nom ou un patient | 0 |

Aucune donnée personnelle ni aucun secret dans les journaux centralisés.

## 6. Sécurité

Loki n'est pas exposé hors du cluster (adresse interne `loki.monitoring.svc:3100`). Consultation uniquement par Grafana, lui-même accessible par `kubectl port-forward`. Alloy n'a que des droits de lecture (dont `pods/log`).

## 7. Limites et suite

- Stockage sur un seul disque : pas de réplication. En production, stockage objet (S3) et plusieurs réplicas.
- Pas d'alerte sur les journaux pour l'instant : à ajouter avec OPS03 (alertes).

## 8. Preuves

`captures/OPS02/` : Loki et Alloy installés, contrôle ENF05, sources Prometheus et Loki actives dans Grafana, recherche dans Explore avec les messages, tableau de bord avec métriques et journaux.
