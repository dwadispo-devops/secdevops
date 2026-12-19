# OPS04 — Notifications vers Slack (alertes et déploiements)

Ticket : DEVOPS-94 · Sprint 7 · Responsable : Fatima Ezzahra ENNASSIRI

## 1. Objectif

Prévenir l'équipe automatiquement (phase **Feedback** du cycle DevOps) : les alertes de supervision (OPS03) et les événements de déploiement d'Argo CD arrivent dans Slack, sans que personne n'ait à surveiller Grafana ou Argo CD.

## 2. Organisation dans Slack

| Salon | Source | Messages |
|---|---|---|
| `#dwadispo-alertes` | Alertmanager | 🔴 ALERTE puis ✅ RÉSOLU, alertes DwaDispo, VM et toutes les alertes critiques |
| `#dwadispo-deploiements` | Argo CD Notifications | ✅ déploiement réussi, ❌ échec de déploiement, ⚠️ application dégradée |

Application Slack « DwaDispo Supervision » avec une seule permission, `incoming-webhook` (écrire dans les salons choisis, rien d'autre : moindre privilège). Deux webhooks, un par salon.

## 3. Secrets

Les adresses des webhooks sont des secrets : stockées uniquement dans des Secrets Kubernetes, jamais dans Git.
- `monitoring/alertmanager-slack` : monté dans le pod d'Alertmanager, lu par `api_url_file`. Vérifié : l'adresse n'apparaît pas dans la configuration exposée par l'API d'Alertmanager.
- `argocd/argocd-notifications-secret` : lu par Argo CD Notifications (`$slack-deploiements-url`).

## 4. Alertmanager (argocd/monitoring.yaml)

- Routage : alertes `DwaDispo.*` et `VM.*`, et toutes les alertes `critical`, vers Slack ; alertes techniques internes (`Watchdog`, `InfoInhibitor`) ignorées.
- Regroupement par alerte et namespace (attente 30 s, regroupement 5 min, rappel toutes les 4 h tant que le problème dure).
- Inhibition : un avertissement est masqué si une alerte critique du même nom est active.
- Message « RÉSOLU » automatique (`send_resolved`).
- CI : nouveau job `amtool check-config` (même version que le cluster, v0.35.1).

## 5. Argo CD Notifications (argocd/notifications.yaml)

- Contrôleur de notifications activé (il était installé mais arrêté).
- Service webhook `slack-deploiements`, 3 déclencheurs (`on-deployed` une fois par révision, `on-sync-failed`, `on-health-degraded`) et 3 modèles de messages.
- Les 4 applications Argo CD sont abonnées par annotation.
- CI : `kubeconform` valide aussi le dossier `argocd/`.

## 6. Résultats en conditions réelles

Alertes reçues dans `#dwadispo-alertes` (aucun échec d'envoi, compteur `alertmanager_notifications_failed_total` à 0) :

| Heure | Message |
|---|---|
| 20:29 | 🔴 DwaDispoRedemarragesEnBoucle (pharmacy-service, prescription-service) |
| 20:30 | 🔴 VMCpuSature (depuis 20:09) |
| 20:34 | ✅ RÉSOLU · DwaDispoRedemarragesEnBoucle |
| 20:35 | ✅ RÉSOLU · VMCpuSature |

Déploiements reçus dans `#dwadispo-deploiements` : « Déploiement réussi · dwadispo-staging » (révision Git) et « Déploiement réussi · monitoring » (version du chart).

## 7. Défaut de la chaîne détecté grâce aux alertes

Analyse des alertes de 20:09-20:35 : chaque merge de documentation sur `develop` relançait toute la CI, et le bot de promotion redéployait les 7 services (commits du bot à 19:24 et 20:00, juste après les documentations d'OPS02 et d'OPS03). Le redémarrage simultané des 6 services Java saturait le CPU de la VM, et les sondes de santé trop lentes provoquaient des redémarrages en boucle.

Correction (PR #39) : `paths-ignore` (`docs/**`, `**/*.md`) sur le déclencheur `push` de la CI. Les PR ne sont pas concernées (le contrôle obligatoire reste présent), et tout push qui modifie du code déclenche toujours la chaîne complète. Preuve : le merge de cette documentation n'a déclenché ni CI sur `develop`, ni commit du bot, ni redémarrage.

Ce cas illustre la boucle de rétroaction DevOps : la supervision a révélé un défaut du pipeline, qui a été corrigé.

## 8. Limites et suite

- Équipe à inviter dans l'espace Slack et dans les deux salons.
- Le réglage du contrôleur de notifications (1 réplique) sera intégré au provisionnement Ansible (OPS05).
- Capacité de la VM : 4 CPU suffisent au repos (environ 50 %), mais saturent lors de redémarrages simultanés. Recommandation : 6 CPU.

## 9. Preuves

`captures/OPS04/` : espace et salons Slack, permission unique de l'application, webhooks (adresses masquées), messages de test, CI avec amtool, configuration d'Alertmanager active, alertes réelles ALERTE et RÉSOLU, notifications de déploiement.

## 9. App of Apps : plus aucun kubectl apply manuel

Avant, les applications du dossier `argocd/` du dépôt de déploiement étaient appliquées à la main (`kubectl apply`). Une modification fusionnée dans Git n'était donc pas appliquée automatiquement.

Mise en place du modèle standard App of Apps (PR secdevops-deploiement #10) :

| Élément | Rôle |
|---|---|
| `bootstrap/racine.yaml` | application racine `dwadispo-racine`, qui surveille le dossier `argocd/` |
| `prune: true` | un fichier supprimé de `argocd/` supprime l'application correspondante |
| `selfHeal: true` | une modification manuelle est annulée : Git reste l'unique source de vérité |
| CI | `kubeconform` valide aussi le dossier `bootstrap/` |

La racine gère 5 ressources : `argocd-notifications-cm`, `dwadispo-staging`, `monitoring`, `logging-loki`, `logging-alloy`. Elle est placée hors du dossier `argocd/` pour ne pas se gérer elle-même. Seul son bootstrap (`kubectl apply -f bootstrap/racine.yaml`, une seule fois) reste manuel ; il sera réalisé par Ansible (OPS05).

### Démonstration : correction des notifications uniquement par Git

Les applications à plusieurs sources (`logging-loki`, `logging-alloy`) n'envoyaient aucun message de déploiement : leur révision unique est vide (elle est dans `revisions`), et le déclencheur `oncePer` basé sur cette révision considérait le message comme déjà envoyé.

Correction (PR secdevops-deploiement #11) :

- le modèle affiche `revisions` quand `revision` est vide ;
- `oncePer` utilise la date de fin de synchronisation (`operationState.finishedAt`).

| Étape | Heure |
|---|---|
| merge de la PR #11 | 21:14:32 |
| configuration appliquée par la racine, sans kubectl apply | 21:17:22 |
| premier message de déploiement de `logging-loki` | 21:17:13 |
| premier message de déploiement de `logging-alloy` | 21:17:44 |

Les applications déjà annoncées (`dwadispo-staging`, `monitoring`) n'ont pas reçu de doublon.
