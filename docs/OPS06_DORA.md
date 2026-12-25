# OPS06 : métriques DORA

## 1. Objectif

Mesurer automatiquement les 4 indicateurs DORA (DevOps Research and Assessment) de la chaîne DwaDispo : fréquence de déploiement, délai des changements, taux d'échec des changements, temps de rétablissement.

## 2. Résultats (historique Git, du 06/12 au 25/12/2026)

| Indicateur | Valeur | Niveau DORA |
|---|---|---|
| Fréquence de déploiement | 7,5 par semaine (21 déploiements) | Élite |
| Délai des changements | 6 min (médiane), 15,9 h (90e centile) | Élite |
| Taux d'échec des changements | 5 % (1 sur 21) | Élite |
| Temps de rétablissement | 19 min | Élite |

Le seul déploiement en échec est `524fec4` (06/12, premier jour de la chaîne CD) : déployé à 16:54, annulé par un retour arrière à 17:13, réappliqué à 17:18.

Le calcul révèle aussi les redéploiements sans changement de code provoqués par des merges de documentation (19/12, 19:24 et 20:00), défaut corrigé par `paths-ignore` (OPS04).

## 3. Approche combinée

| Partie | Source | Indicateurs | Déclenchement |
|---|---|---|---|
| A | historique Git des deux dépôts | les 4, avec l'historique complet | workflow `Métriques DORA` : chaque lundi 06:17 UTC, à la demande, sur les PR du script |
| B | métriques d'Argo CD dans Prometheus | fréquence, taux d'échec, temps de rétablissement, en continu | règles d'enregistrement chaque minute, tableau de bord Grafana `DwaDispo · DORA` |

## 4. Partie A : calcul depuis Git (`dora/dora.py`, dépôt secdevops-deploiement)

| Élément | Définition |
|---|---|
| déploiement | commit `staging : secdevops <version>` sur `main` du dépôt de déploiement |
| changement | merge sur `develop`, hors documentation seule (non déployée) |
| délai | du merge au premier déploiement qui le contient (`git merge-base --is-ancestor`) |
| échec | déploiement annulé par `Revert "staging : secdevops <version>"` |
| rétablissement | du déploiement au retour arrière |
| périmètre | changements postérieurs au premier déploiement ; fenêtres de 7 jours, 30 jours et depuis le début |

Dépôts publics : lecture par `git` uniquement, permissions `contents: read`, aucun secret. Rapport dans le résumé de l'exécution, données dans l'artefact `dora.json` (90 jours). Rapport identique entre la VM et GitHub Actions.

## 5. Partie B : mesure en continu

- ServiceMonitor `argocd-metrics` (application `monitoring`, `additionalServiceMonitors`), collecte toutes les 30 s.
- PrometheusRule `dwadispo-dora` :

| Série | Calcul |
|---|---|
| `dora:synchronisations_reussies:total` | `argocd_app_sync_total` de dwadispo-staging, `Succeeded`, hors simulations (`dry_run`) |
| `dora:synchronisations_en_echec:total` | idem, `Error` ou `Failed` |
| `dora:application_degradee` | 1 si dwadispo-staging est `Degraded`, `Missing` ou `Unknown` (`Progressing` exclu) |
| `dora:debut_incident` | 1 à la minute du passage de 0 à 1 |

- Tests promtool en CI (scénario : 3 déploiements, 1 échec, panne de 2 minutes).
- Tableau de bord : fréquence par jour, déploiements, taux d'échec, temps de rétablissement moyen (« aucun incident » s'il n'y en a pas, plutôt qu'un 0 trompeur), incidents ; couleurs selon les seuils DORA.
- Démonstration : le merge de la PR #19 a été compté automatiquement (compteur passé de 1 à 2 à la fin de la synchronisation, environ 2 min 30 s avec les hooks).

## 6. Seuils utilisés

| Niveau | Fréquence | Délai | Taux d'échec | Rétablissement |
|---|---|---|---|---|
| Élite | au moins 1 par jour | moins d'un jour | 5 % ou moins | moins d'une heure |
| Élevé | au moins 1 par semaine | moins d'une semaine | 10 % ou moins | moins d'un jour |
| Moyen | au moins 1 par mois | moins d'un mois | 15 % ou moins | moins d'une semaine |

## 7. Limites

- Pas d'environnement de production : les indicateurs portent sur le staging.
- Délai mesuré jusqu'au commit de déploiement ; Argo CD détecte le changement par interrogation de Git (jusqu'à 6 min observées, pas de webhook car la VM n'est pas joignable depuis Internet), puis la synchronisation dure environ 2 min 30 s avec les hooks.
- Échecs détectés par les retours arrière (convention `Revert`) et, en continu, par l'état de santé d'Argo CD ; un correctif livré sans retour arrière n'est pas compté.
- Partie B limitée à la rétention de Prometheus (7 jours) ; le compteur d'Argo CD repart de zéro au redémarrage du contrôleur (géré par `increase`).
- La validation kubeconform dépend du téléchargement des schémas depuis raw.githubusercontent.com (échec réseau ponctuel le 25/12, relance réussie) ; amélioration possible : cache des schémas.

PR : secdevops-deploiement #16 à #20.
