# SEC01 — Analyse statique de sécurité (SAST) avec SonarQube Cloud

Ticket : DEVOPS-49 · Sprint 6 · Responsable : Fatima Ezzahra ENNASSIRI

## 1. Objectif

Analyser automatiquement le code source des 7 composants de DwaDispo à chaque Pull Request et **bloquer la fusion** si le nouveau code introduit une vulnérabilité, un bug, un manque de couverture ou de la duplication.

## 2. Choix de l'outil

| Critère | SonarQube Cloud |
|---|---|
| Langages | Java (Spring Boot) et TypeScript (Angular) dans un seul outil |
| Hébergement | service géré : aucun serveur à maintenir sur la VM |
| Coût | plan Free : code public illimité, jusqu'à 5 membres |
| Intégration | décoration des Pull Requests GitHub, quality gate interrogeable par la CI |
| Référentiels | règles reliées aux CWE et à l'OWASP Top 10 |

Limite du plan Free : seules la branche principale et les PR qui la ciblent sont analysées. La branche principale Sonar des 7 projets a donc été renommée en `develop` (API `project_branches/rename`), car c'est la branche d'intégration de l'équipe.

## 3. Organisation

- Organisation SonarQube Cloud : `dwadispo-devops`.
- Monorepo : un projet Sonar par composant, clé `dwadispo-devops_<service>` :
  auth-service, pharmacy-service, prescription-service, medication-service, api-gateway, eureka-server, frontend.
- Backend : `sonar-maven-plugin` 5.8.0.7211 (version figée), couverture JaCoCo (`target/site/jacoco/jacoco.xml`).
- Frontend : action `SonarSource/sonarqube-scan-action@v8`, configuration `frontend/sonar-project.properties`, couverture Vitest (`@vitest/coverage-v8`, rapport LCOV).

## 4. Intégration dans le pipeline CI

Fichier : `.github/workflows/ci.yml`.

1. `changes` détecte les composants modifiés.
2. `test (<service>)` : tests et couverture, puis **Analyse SonarQube (quality gate bloquante)**.
3. `package` construit les images, `deploy (staging)` fait la promotion GitOps (sur push uniquement).
4. `CI (résultat)` agrège tous les jobs : c'est le contrôle obligatoire des règles de protection de `develop` et `main`.

Principe « Clean as You Code » :

| Événement | `sonar.qualitygate.wait` | Effet |
|---|---|---|
| Pull Request vers `develop` | `true` | la CI attend le verdict ; quality gate en échec ⇒ PR bloquée |
| Push sur `develop` | `false` | met à jour le tableau de bord sans bloquer |

Sécurité du pipeline :
- le jeton `SONAR_TOKEN` est stocké uniquement dans les secrets GitHub ;
- l'analyse ne s'exécute pas pour les PR venant d'un fork (`head.repo.full_name == github.repository`) : le secret n'est jamais exposé à du code externe ;
- `fetch-depth: 0` pour que Sonar identifie précisément le nouveau code.

## 5. Quality gate « Sonar way » (nouveau code)

| Condition | Seuil d'échec |
|---|---|
| Note de fiabilité | moins bonne que A |
| Note de sécurité | moins bonne que A |
| Note de maintenabilité | moins bonne que A |
| Couverture | < 80 % |
| Lignes dupliquées | > 3 % |
| Security Hotspots revus | < 100 % |

## 6. Démonstration du blocage

PR #23 : la quality gate a d'abord **refusé** la PR (couverture insuffisante du nouveau code, puis note de fiabilité D due à 6 défauts dans les tests). Après correction, la quality gate est passée à OK, couverture du nouveau code 100 %, et la fusion a été autorisée.

## 7. Résultats et traitement des alertes

Première analyse complète de `develop` : 17 problèmes ouverts.

| Traitement | Nombre | Détail |
|---|---|---|
| Corrigés dans le code | 9 | expressions régulières ReDoS, drapeaux Unicode, `equals`/`hashCode`/`toString` des records contenant des tableaux, promesses non traitées (frontend) |
| Acceptés (justifiés) | 7 | CSRF (java:S4502), auth-service et pharmacy-service |
| Faux positifs (justifiés) | 2 | journalisation (java:S5145), ReDoS QUANTITY (java:S8786) après correction |
| Maintenabilité corrigée | 1 | constante `SOURCE` (java:S1845, Blocker), PR #28, avec l'accord de l'autrice |

Justifications enregistrées dans SonarQube Cloud :
- **CSRF accepté** : API sans état (`SessionCreationPolicy.STATELESS`), authentification par en-tête `Authorization: Bearer` (jeton en `sessionStorage`), aucun cookie d'authentification ; un autre site ne peut pas faire envoyer le jeton par le navigateur.
- **Journalisation, faux positif** : la valeur journalisée est une énumération (`DetectedFileType`), pas une donnée saisie ; aucune donnée patient dans les journaux (ENF05).
- **ReDoS QUANTITY, faux positif après correction** (PR #24) : ajout d'un lookbehind négatif `(?<!\d)` et de quantificateurs possessifs. Mesure sur une suite de chiffres :

| Taille | Avant | Après |
|---|---|---|
| 10 000 chiffres | 287 ms | 1 ms |
| 40 000 chiffres | 3 804 ms | 0 ms |
| 80 000 chiffres | 12 519 ms | 1 ms |

Résultats identiques sur des libellés réels (« 500 MG », « 1,5 G », « 2.5 ML »).

État final sur `develop` (problèmes ouverts) :

| Composant | Sécurité | Fiabilité | Maintenabilité |
|---|---|---|---|
| auth-service | 0 | 0 | 0 |
| pharmacy-service | 0 | 0 | 0 |
| prescription-service | 0 | 0 | 0 |
| medication-service | 0 | 0 | 0 |
| api-gateway | 0 | 0 | 1 (signalé à l'auteur) |
| eureka-server | 0 | 0 | 0 |
| frontend | 0 | 0 | 3 (signalés à l'autrice) |

Les 7 quality gates sont au statut **Passed**.

## 8. Hygiène de sécurité

- Jeton temporaire utilisé pour le renommage des branches : **révoqué** après usage.
- Application GitHub SonarQube Cloud limitée au seul dépôt `secdevops` (moindre privilège).
- Aucun secret dans le dépôt ; détection complémentaire par gitleaks (SEC03).

## 9. Limites et améliorations

- **Maven Central (HTTP 429)** : refus répétés de téléchargement (plugin Sonar, dépendances de la construction Docker). Contournement : relance du job en échec. Amélioration proposée : cache Maven dans la CI et dans les Dockerfiles, nouvelle tentative automatique.
- Plan Free : pas d'analyse des branches de fonctionnalité, seulement des PR vers `develop`.
- Couverture inégale selon les services (api-gateway et eureka-server faibles) : à améliorer dans les sprints suivants.

## 10. Preuves (captures)

`captures/SEC01/` : projets SonarQube Cloud, quality gate, pipeline CI, PR #23 bloquée puis acceptée, alerte corrigée et faux positif, PR #28 avec relecture, bilan sécurité/fiabilité à 0, jeton révoqué, application GitHub restreinte.
