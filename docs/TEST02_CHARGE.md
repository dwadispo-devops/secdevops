# TEST02 : test de charge (k6)

## 1. Objectif

Mesurer le comportement du staging sous plusieurs visiteurs simultanés : temps de réponse, erreurs, consommation de la VM, et trouver le premier point de blocage.

## 2. Méthode

| Élément | Détail |
|---|---|
| outil | k6 2.4.0 (Grafana Labs), image officielle `grafana/k6:2.4.0` |
| scénario | `staging/charge/charge.js` (dépôt de déploiement) : accueil, recherche de médicament, pharmacies proches, pharmacies de garde, 1 à 3 s de réflexion entre deux pages |
| charge | montée à 10 visiteurs (1 min), puis 30 (2 min), puis descente (1 min) |
| seuils | erreurs < 1 %, 95e centile < 2 s, aucune réponse 429 |
| chemin | par l'Ingress (`traefik.kube-system.svc.cluster.local`), pages publiques uniquement (aucun compte créé) |
| lancement | CronJob `k6-charge` suspendu, déclenché à la demande : `kubectl -n dwadispo-staging create job charge-$(date +%Y%m%d-%H%M) --from=cronjob/k6-charge` |
| sécurité | Pod Security Standards `restricted`, système de fichiers en lecture seule |

Un test de charge sature volontairement la VM : il est lancé à la demande (avant une version), et non à chaque déploiement.

## 3. Résultats

| Mesure | Test 1 (pendant une synchronisation) | Test 2 (staging seul) |
|---|---|---|
| requêtes | 1 528 (6,2/s) | 1 836 (7,5/s) |
| médiane | 80 ms | 15 ms |
| 95e centile | 2,08 s | 48 ms |
| maximum | 6,96 s | 276 ms |
| erreurs | 0 % | 0,38 % (7 réponses 429) |
| CPU de la VM (maximum) | 95 % | 54 % |

Le test 1 s'est déroulé pendant une synchronisation : les hooks (import des médicaments, ZAP, tests E2E) consommaient la VM en même temps. Le test 2 mesure le staging seul : 30 visiteurs simultanés sont servis en 15 ms (médiane), avec de la marge.

## 4. Découvertes

### 4.1 Défaut corrigé : tous les visiteurs partageaient un seul quota SEC06

Dans le test 2, 7 requêtes ont été refusées (429) alors que la VM restait sous 55 % de CPU.

| Étape | Adresse vue |
|---|---|
| poste client | adresse réelle |
| équilibreur intégré de k3s (`externalTrafficPolicy: Cluster`) | remplacée par `10.42.0.1` |
| Traefik | transmet `10.42.0.1` dans `X-Forwarded-For` |
| nginx (SEC06, `SEC06_TRUSTED_PROXY=unix:`) | voit l'adresse du pod Traefik pour tout le monde |

La limite de l'API (10 requêtes/s, rafale 20) et celle de l'authentification (10/min) s'appliquaient donc à l'ensemble du site : quelques dizaines de visiteurs auraient suffi à faire refuser des utilisateurs légitimes.

Correction sans modification de code (secdevops-deploiement #25) :

- rôle Ansible `k3s` : `HelmChartConfig` de Traefik en `externalTrafficPolicy: Local`, appliqué par ansible-pull ;
- frontend du staging : `SEC06_TRUSTED_PROXY=10.42.0.0/16`, variable prévue par SEC06 (`real_ip_header X-Forwarded-For`, `real_ip_recursive on`).

Preuve : pour une visite depuis le poste Windows, nginx voit `192.168.169.1` (adresse réelle) au lieu de `10.42.0.242`. Chaque client a désormais son propre quota.

### 4.2 Coût des hooks de synchronisation

Chaque synchronisation relance l'import des médicaments (jusqu'à 0,7 cœur), ZAP (0,8 cœur) et les tests E2E (1 cœur) : la VM monte à 95 % et les temps de réponse se dégradent (95e centile multiplié par 43). Un déploiement en période chargée affecterait les utilisateurs ; l'import pourrait être limité aux changements de données.

### 4.3 Robustesse de la CI

Pendant ce ticket, Ansible Galaxy a répondu 503 et bloquait toutes les PR du dépôt de déploiement. La collection `kubernetes.core` est désormais mise en cache et, si Galaxy ne répond pas, installée à la même version depuis son dépôt GitHub officiel (secdevops-deploiement #24).

## 5. Limites

- k6 tourne dans un seul pod, donc avec une seule adresse : après la correction, il dispose du quota d'un seul client, et des 429 au-delà de 10 requêtes/s sont le comportement voulu. Mesurer la capacité pour de nombreux clients distincts demanderait plusieurs générateurs de charge.
- Résultats disponibles dans les journaux du Job (pas d'export vers Prometheus).
- Mesures sur le staging (une VM de 4 CPU), pas sur un environnement de production.

## 6. Références

PR : secdevops-deploiement #23 (scénario et CronJob), #24 (CI : cache et source de secours), #25 (adresse réelle des clients).
