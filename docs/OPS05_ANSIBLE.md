# OPS05 : infrastructure en code (Ansible)

## 1. Objectif

Décrire en code tout ce qui avait été fait à la main sur la VM (k3s, Argo CD, Secrets, application racine), pour pouvoir reconstruire l'environnement automatiquement, et corriger seul toute dérive.

## 2. Répartition des responsabilités

| Couche | Outil | Déclenchement |
|---|---|---|
| application, supervision, journaux | Argo CD (App of Apps) | en continu, à partir de Git |
| k3s, Argo CD, Secrets, application racine | Ansible | `ansible-pull`, toutes les 30 min et 5 min après le démarrage |
| vérification du code | CI déploiement | à chaque PR |

## 3. Structure (dépôt secdevops-deploiement, dossier `ansible/`)

| Élément | Rôle |
|---|---|
| `inventaire/hosts.yml` | hôte `localhost` (`ansible_connection: local`), groupe `vm_devops` |
| `inventaire/group_vars/vm_devops/main.yml` | versions, DNS, utilisateur, liste des Secrets (noms uniquement) |
| `inventaire/group_vars/vm_devops/vault.yml` | valeurs des 5 Secrets, chiffrées (Ansible Vault, AES-256) |
| `requirements.txt`, `requirements.yml` | versions figées : ansible-core 2.21.7, ansible-lint 26.11.1, kubernetes 37.0.3, kubernetes.core 7.0.0 |
| `.ansible-lint` | profil `production` |

| Rôle | Contenu |
|---|---|
| `k3s` | installation de k3s v1.37.3+k3s1 si absente, `config.yaml` (runtime-request-timeout=30m, resolv-conf), `resolv.conf`, redémarrage uniquement si un fichier change, accès kubectl de l'administrateur (`.kube` en 0700) |
| `argocd` | manifeste officiel v3.6.4 personnalisé par Kustomize (applicationset 0, dex 0, notifications 1), server-side apply, attente de disponibilité |
| `secrets` | grafana-admin, alertmanager-slack, argocd-notifications-secret, dwadispo-secrets, ghcr-pull ; `no_log` |
| `bootstrap` | application racine `dwadispo-racine`, suppression des pods restés dans l'état Unknown |
| `automatisation` | service et minuteur systemd `dwadispo-ansible-pull` |

## 4. Secrets

- Valeurs lues dans le cluster et envoyées directement au chiffrement, jamais affichées ni écrites en clair.
- Mot de passe du coffre : `~/.config/dwadispo/vault-pass` (0600), hors dépôt, sauvegardé hors de la VM.
- La CI n'a pas besoin du mot de passe : le coffre est exclu d'ansible-lint.

## 5. Idempotence et preuves

| Rôle | 1re exécution | 2e exécution |
|---|---|---|
| k3s | changed=1 (`.kube` passe de 0755 à 0700) | changed=0 |
| argocd | changed=1 (prise de propriété des champs), aucun pod redémarré | changed=0 |
| secrets | prise de propriété, empreintes SHA-256 du contenu identiques | changed=0 |
| bootstrap | changed=1 | changed=0 |

Avant l'application d'Argo CD, `kubectl diff --server-side` a montré que seuls 6 RoleBindings recevaient un `namespace` explicite (sans effet sur les droits).

Correction automatique d'une dérive : `argocd-dex-server` passé à 1 réplique à la main, remis à 0 par le passage suivant d'ansible-pull ; passages suivants changed=0.

## 6. Défauts trouvés et corrigés

| Défaut | Cause | Correction |
|---|---|---|
| webhook Slack effacé quelques secondes à chaque exécution | le même propriétaire server-side apply (`ansible`) pour le manifeste d'Argo CD (Secret vide) et pour le rôle secrets | un propriétaire par rôle (`ansible-argocd`, `ansible-secrets`, `ansible-bootstrap`) |
| `var-naming[no-role-prefix]` en CI | variable de rôle sans préfixe | `bootstrap_pods_inconnus` ; Python 3.12 fixé en CI comme sur la VM |
| dossier Kustomize introuvable | expression Jinja imbriquée | variable de rôle `argocd_dossier_travail` |
| 2e passage d'ansible-pull : `no hosts to target` | l'étape interne de récupération cible `localhost` ou le nom réel de la machine, sans tenir compte de `--limit` | hôte d'inventaire `localhost` |
| 2e passage d'ansible-pull : `no vault secrets found` | l'étape interne charge le coffre mais ne reçoit pas `--vault-password-file` | variable d'environnement `ANSIBLE_VAULT_PASSWORD_FILE` du service |

Les deux défauts d'ansible-pull n'apparaissaient qu'au deuxième passage, quand le clone local existe : d'où l'importance de tester plusieurs passages.

## 7. Reconstruire une VM neuve

1. Installer Ubuntu 24.04, puis `sudo apt-get install -y pipx git`.
2. `pipx install ansible-core==2.21.7 && pipx inject ansible-core kubernetes==37.0.3`.
3. Cloner `secdevops-deploiement`, puis `ansible-galaxy collection install -r ansible/requirements.yml`.
4. Recréer `~/.config/dwadispo/vault-pass` (0600) à partir de la sauvegarde.
5. Depuis `ansible/` : `ansible-playbook site.yml --vault-password-file ~/.config/dwadispo/vault-pass --ask-become-pass`.

Le playbook installe k3s, Argo CD, les Secrets et la racine ; Argo CD déploie ensuite toute la chaîne, et ansible-pull prend le relais.

## 8. Limites et suite

- Un échec d'ansible-pull n'est visible que dans `journalctl -u dwadispo-ansible-pull` : pas encore d'alerte Slack.
- Le mot de passe du coffre est stocké en clair sur la VM (0600), comme tout secret de démarrage ; une solution externe (Vault de HashiCorp, SOPS avec KMS) serait l'étape suivante.
- ansible-pull applique `main` : la protection de cette branche (PR et CI obligatoires) est essentielle.
- Les étapes 1 à 4 de la reconstruction restent manuelles.
