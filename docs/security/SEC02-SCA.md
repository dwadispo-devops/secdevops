# DEVOPS-50 - SEC02 : Software Composition Analysis

## Implementation

- OWASP Dependency-Check Maven 12.1.8.
- Analyse des six microservices Maven.
- Seuil bloquant Maven : CVSS >= 7.
- Analyse frontend avec npm audit.
- Seuil bloquant npm : high et critical.
- Rapports Maven HTML et JSON.
- Rapport npm JSON.
- Conservation des rapports CI pendant 7 jours.
- Integration des controles SCA dans GitHub Actions.
- Utilisation du secret GitHub Actions NVD_API_KEY.
- Un runner unique execute les six scans Maven dans l'ordre, partageant le cache Maven et la base NVD locale.
- Retry externe limite aux reponses HTTP 429, avec temporisation progressive 30/60/120/240 secondes.
- Les erreurs autres que 429, notamment les vulnerabilites CVSS >= 7, ne sont jamais rejouees ni masquees.
- La base NVD est alimentee par l'API NVD avec `NVD_API_KEY`, puis sauvegardee dans le cache apres les scans.
- Aucun miroir Maven alternatif n'est configure sans approbation explicite et verification d'integrite.

## Remediation DEVOPS-50

Les rapports OWASP HTML/JSON des artefacts du run GitHub Actions `49440914481` ont ete analyses. Les observations CVSS >= 7 ont ete regroupees par dependance afin d'eviter les corrections redondantes :

| Groupe commun | Versions observees | Correction preparee | Services concernes |
|---|---|---|---|
| Tomcat embarque 11.x | 11.0.24 | Spring Boot 4.1.2 / 4.0.10, qui gere une version Tomcat corrigee | auth, eureka, pharmacy |
| Tomcat embarque 10.1.x | 10.1.30, 10.1.48 | Spring Boot 3.5.16, qui gere la ligne Tomcat 10.1 compatible Java 21 | medication, prescription |
| Spring Boot / Framework | Boot 3.3.4 et 3.5.7; Spring 6.1.13 et 6.2.12 | Boot 3.5.16; les services Boot 4 passent aux correctifs 4.1.2/4.0.10 | medication, prescription, auth, eureka, pharmacy |
| Spring Security | 6.5.6 | Herite de Spring Boot 3.5.16 et de la gestion Spring Security correspondante | prescription |
| Spring AI | 1.1.8 | 1.1.10 via le BOM Spring AI | prescription |
| Springdoc / DOMPurify | Springdoc 2.6.0, DOMPurify 3.1.4 | Springdoc 2.8.9 | medication |
| HttpClient5 / HttpCore5 / FreeMarker | 5.5.1/5.5.2, 5.3.6, 2.3.34 | Versions gerees par Boot/Cloud mis a jour; a confirmer par le prochain rapport | eureka, prescription |

Exemples de CVE directement observes dans les rapports : CVE-2026-65637, CVE-2026-65905 et CVE-2026-71290; CVE-2024-50379, CVE-2025-24813 et CVE-2026-54512; CVE-2026-40971, CVE-2026-47838 et CVE-2026-59318. Les rapports contiennent aussi des occurrences du meme CVE sur plusieurs artefacts transitifs; elles ne constituent pas des corrections distinctes.

Les versions de remediation retenues restent sur Java 21. Spring Boot 3.5.16 demande Java 17 minimum et prend en charge Java 21; Spring Cloud 2025.1.4 est publie pour Boot 4.0.9 et compatible Boot 4.1.2, ce qui justifie les mises a jour de BOM retenues. La confirmation definitive des CVE apres remediation depend d'un nouveau run CI avec Dependency-Check et ne doit pas etre presume ici.

## Corrections frontend

- Mise a jour Angular vers 22.3.3.
- Angular Build et CLI vers 22.3.1.
- Mise a jour des dependances transitives.
- Reconstruction du package-lock.json.

## Validation locale

- Audit initial : 7 vulnerabilites.
- Audit final : 0 vulnerabilite.
- Installation npm ci : OK.
- Build Angular : OK.
- Tests Angular : 204/204 OK.
- Fichiers de tests : 27/27 OK.
- Git diff --check : OK.

## Limites

- Avertissements SCSS et CommonJS non bloquants.
- Avertissement de deprecation dts-resolver.
- Scan Maven/NVD a revalider dans GitHub Actions apres configuration du secret NVD_API_KEY.
- Le secret NVD_API_KEY est reference par le workflow mais n'etait pas present dans les secrets du depot lors du diagnostic.
- Le run GitHub Actions 49440914481 (PR #26, commit de merge 93e2be7 issu de 53ecf3e) a confirme une resolution Maven Central HTTP 429 pour api-gateway et des echecs de seuil CVSS >= 7 pour les cinq autres services.
- Les parametres `maven.wagon.http.retryHandler.*` passes en ligne de commande n'ont pas fourni de backoff observable et sont remplaces par un retry de workflow explicitement conditionne a 429.
- Les logs confirment que NVD a ete telecharge (446642 enregistrements annonces); les erreurs de longueur d'URL de certains CVE restent visibles et ne sont pas traitees comme une reussite de mise a jour.
- La version OWASP Dependency-Check Maven 12.1.8 existe bien dans Maven Central.
- Validation CI distante en attente de la PR.
- Aucun changement Docker ou code metier.

## Validation de la remediation

## Analyse du run CI 49621584531

Les six rapports JSON OWASP ont ete telecharges depuis l'artefact `sca-maven-reports`. Les corrections compatibles et disponibles dans Maven Central sont :

| Dependances | Version observee | Version verifiee | CVE >= 7 | Services | Resultat |
|---|---:|---:|---|---|---|
| `org.webjars:swagger-ui` | 5.36.0 / DOMPurify 3.4.17 | aucune version > 5.36.0 disponible | CVE-2026-144292 (10.0), CVE-2026-140391 | api-gateway, auth, eureka, medication, pharmacy, prescription | Bloque : aucune version Swagger UI corrigee publiee dans Central ; ne pas supprimer la CVE. |
| `httpclient5` | 5.5.2 | 5.6.4 | CVE-2026-71290 (9.1) | eureka, prescription | Corrige et resolu par Maven Wrapper. |
| `httpcore5` | 5.3.6 | 5.4.3 | CVE-2026-54399, CVE-2026-54428 (7.5) | eureka, prescription | Corrige et resolu par Maven Wrapper. |
| `org.postgresql:postgresql` | 42.7.11 | 42.7.12 | CVE-2026-54291 (8.2) | auth, medication, pharmacy, prescription | Corrige et resolu par Maven Wrapper. |
| Spring Framework | 6.2.19 | 7.0.9 (OSS) | CVE-2026-47884 a CVE-2026-47893, CVE-2026-59282/59283, CVE-2026-59313 | medication, prescription | Bloque : Boot 3.5.16 est sur Spring 6.2.x ; migration Boot 4 necessaire. Spring 6.2.20 est Enterprise-only. |
| Kotlin stdlib | 1.9.25 | 2.4.20 | CVE-2026-53914 (9.8 dans le rapport) | prescription | Corrige et resolu par Maven Wrapper ; transitif de Google GenAI. |
| `protobuf-java` | 3.25.5 | 4.29.6 | CVE-2026-0994 (8.2 dans le rapport) | prescription | Version Java mise a jour et resolue. L'avis officiel concerne le parseur Python ; la correspondance Java du scanner reste a revalider. |
| Spring AI | 1.1.8 | 2.0.1 OSS / 1.1.9 Enterprise | CVE-2026-47851, CVE-2026-47852, CVE-2026-59318 | prescription | Bloque sans migration : 2.0.1 suit Spring Boot 4 ; 1.1.9 est Enterprise-only. |
| Spring Security | 6.5.11 | 7.0.7 OSS / 6.5.12 Enterprise | CVE-2026-47841, CVE-2026-41707, CVE-2026-59270 | prescription | Bloque sans migration Boot 4 ou abonnement Enterprise. |
| Log4j API | 2.24.3 | non requis | CVSS 6.9 | medication, prescription | Sous le seuil CVSS 7 ; conserve dans le rapport, non bloquant. |

La verification officielle confirme notamment que Spring AI 2.0.1 est la correction OSS de la branche 2.x, que Spring Framework 6.2.x ne recoit plus de correctif OSS, et que Spring Security 6.5.12 est Enterprise-only. Les pins appliques ne modifient ni le workflow CI, ni le seuil `-DfailBuildOnCVSS=7`, ni les analyseurs.

## Corrections du run CI 49618697155

- `swagger-ui` 5.35.1 embarquait DOMPurify 3.4.17 et exposait CVE-2026-144292 (CVSS 10.0). Le WebJar `org.webjars:swagger-ui:5.36.0` est disponible dans Maven Central et est force par dependency management dans les cinq services utilisant Springdoc : `api-gateway`, `auth-service`, `pharmacy-service`, `medication-service` et `prescription-service`.
- Les versions Springdoc restent `3.2.1` pour les services Spring Boot 4 et `2.8.9` pour les services Spring Boot 3 ; seule la ressource Swagger UI transitive est corrigee.
- La base NVD est maintenant initialisee dans une etape dediee avec `update-only`. Cette etape doit reussir avant les six scans. Chaque scan utilise ensuite `autoUpdate=false`, conserve son code de retour, produit HTML/JSON et continue vers le service suivant. Le job echoue finalement si au moins un scan echoue.
- Le pipeline Maven est execute temporairement avec `set +e` autour de la pipeline `mvn | tee`, puis `PIPESTATUS[0]` est lu avant le retour a `set -e`. Les retries restent limites aux erreurs HTTP 429.

### Limitation OSS Index

Dependency-Check 12.1.8 desactive l'analyseur OSS Index lorsque les identifiants ne sont pas fournis, car l'authentification est requise par OSS Index. Cette limitation est documentee dans les logs ; elle ne desactive ni l'analyse NVD, ni RetireJS, ni les autres analyseurs, et ne modifie pas le seuil bloquant CVSS >= 7. Aucun identifiant OSS Index n'est ajoute au workflow sans secret configure.

### Validation

- Rapports recuperes : `sca-auth-service`, `sca-eureka-server`, `sca-medication-service`, `sca-pharmacy-service`, `sca-prescription-service`.
- `git diff --check` : OK.
- YAML CI : valide; seuil `-DfailBuildOnCVSS=7`, retry 429, scans sequentiels, cache Maven/NVD et rapports individuels conserves.
- Tests locaux : non concluants dans cet environnement. `auth-service` a ete bloque par une erreur d'ecriture concurrente dans le depot Maven utilisateur; `eureka-server` a atteint la compilation mais a echoue sur l'injection du compilateur `javac`; medication/prescription n'exposent qu'un wrapper Unix `mvnw` sans `mvnw.cmd` sous PowerShell. Aucun resultat de test vert n'est declare.
- La CI distante n'est pas declaree reussie avant execution d'un nouveau run.

## Phase 2 - Migration Boot 4 des services restants

La migration autorisee de `medication-service` et `prescription-service` est preparee sans changement du workflow CI ni des seuils SCA.

| Composant | Avant | Apres | Verification |
|---|---:|---:|---|
| Spring Boot | 3.5.16 | 4.1.2 | POM disponible dans Maven Central; compilation Java 21 OK |
| Tomcat | 10.1.60 | 11.0.27 | Ligne Tomcat 11 geree par Boot 4; compilation OK |
| Spring Framework | 6.2.x | 7.0.x gere par Boot 4.1.2 | Les CVE de la ligne 6.2 restent bloquantes tant que ces services restent sous Boot 3 |
| Spring Cloud | 2025.0.0 (prescription) | 2025.1.5 | BOM resolu; train compatible Boot 4.1.x |
| Spring AI | 1.1.8 | 2.0.3 | BOM et starters resolus; correction OSS de la branche 1.x/2.x applicable a Boot 4 |
| Springdoc | 2.8.9 | 3.2.1 | Distribution Boot 4 resolue |
| Tomcat, JPA, Kafka, Jackson, JWT, Testcontainers | versions gerees Boot 3 | versions gerees Boot 4 | compilation des deux services OK; aucune fonctionnalite metier supprimee |

Les pins deja prepares sont conserves : PostgreSQL `42.7.12`, HttpClient5 `5.6.4`, HttpCore5 `5.4.3`, Kotlin `2.4.20` et Protobuf Java `4.29.6`. Ils sont toujours resolus dans les POM apres alignement Boot 4. La declaration duplicate de `spring-boot-starter-actuator` a ete retiree d'eureka-server.

### Blocage Swagger UI / DOMPurify

Le WebJar officiel `org.webjars:swagger-ui:5.36.0` embarque encore DOMPurify `3.4.17`. DOMPurify corrige la CVE-2026-144292 a partir de `3.5.0`, mais aucune distribution Swagger UI officielle publiee dans Maven Central n'embarque cette version corrigee. Aucun override local, repackage non officiel ou suppression de CVE n'est applique : la CVE CVSS 10 reste donc un blocage CI a traiter lorsqu'une distribution officielle verifiable sera disponible.

### Validation de phase 2

- JDK Temurin 21.0.12.1 avec `javac` et Maven 3.9.16 disponibles.
- Compilation `-DskipTests compile` reussie pour les six services.
- Les tests n'ont pas ete relances, car ils peuvent necessiter les services externes et Docker, explicitement hors perimetre.
- Le workflow CI n'a pas ete modifie; les rapports HTML/JSON, les six scans sequentiels et le seuil CVSS >= 7 sont preserves.
- La phase 2 est techniquement prete pour revue, mais la livraison reste bloquee par Swagger UI/DOMPurify et par la revalidation SCA distante. La phase 3 ne doit commencer qu'apres validation de ces points.

## Validation finale locale - run 49891385072

### Couverture Medication

La suite non-Docker executee localement couvre 56 tests et atteint 54% de lignes. Le seuil JaCoCo de 70% n'a pas ete reduit ni contourne.

L'analyse JaCoCo montre que l'ecart provient principalement des composants dont la couverture est apportee par les tests Testcontainers non executes localement :

| Composant | Lignes non couvertes | Test apportant la couverture attendue |
|---|---:|---|
| MedicationSearchRepository | 26 | MedicationSearchIntegrationTest |
| MedicationFinancialRepository | 7 | MedicationFinancialIntegrationTest |
| MedicationRepository | 44 | MedicationImportIntegrationTest / MedicationCnopsIntegrationTest |
| MedicationImportRunner | 42 | MedicationImportIntegrationTest / MedicationCnopsIntegrationTest |
| MedicationSearchService | 5 | MedicationSearchIntegrationTest |

Ces tests couvrent des requetes PostgreSQL, Flyway, l'import et l'indexation ; ils ne sont pas remplacables fidelement par des tests unitaires sans reduire la valeur de verification. Leur execution CI avec PostgreSQL/Testcontainers doit apporter plus que les 72 lignes necessaires pour depasser 70%. Aucun test unitaire artificiel n'a ete ajoute.

### CVE-2026-53914 - Kotlin

Le rapport du run 49891385072 associait la CVE a `kotlin-stdlib-common:1.9.10`. Le dependency tree actuel resout `kotlin-stdlib-common:1.9.25`.

La source JetBrains et le CVE record precisent que la vulnerabilite concerne la deserialisation non sure des metadonnees du build cache du plugin Kotlin, corrigee en Kotlin 2.4.20. Il s'agit d'une vulnerabilite de toolchain/build, pas d'une execution runtime de `kotlin-stdlib-common`.

Preuves :

- https://www.jetbrains.com/privacy-security/issues-fixed/
- https://nvd.nist.gov/vuln/detail/CVE-2026-53914
- le GitHub Advisory identifie `org.jetbrains.kotlin:kotlin-gradle-plugin` comme package concerne ; aucun plugin Gradle Kotlin n'est utilise par `prescription-service`.

Proposition de suppression strictement ciblee, a revoir et a autoriser avant activation :

```xml
<suppress>
  <cve>CVE-2026-53914</cve>
  <sha1>empreinte-du-jar-identifie-dans-le-rapport-a-confirmer</sha1>
  <notes>Faux positif de scope : le rapport vise kotlin-gradle-plugin/build cache ; la dependance runtime est kotlin-stdlib-common:1.9.25.</notes>
</suppress>
```

Ce bloc n'est pas active dans le depot.

Le fichier de revue correspondant est `docs/security/owasp-suppressions-review.xml`.
Il n'est pas reference par la CI et ne peut pas etre pris en compte par Dependency-Check
avant approbation explicite du responsable securite. La CVE Swagger UI / DOMPurify
n'y figure volontairement pas et reste un risque ouvert.

### CVE-2026-0994 - Protobuf

La dependance effectivement resolue est `com.google.protobuf:protobuf-java:4.29.6`. Les sources officielles decrivent la CVE comme une faiblesse du parseur JSON Python `google.protobuf.json_format.ParseDict`, et non de l'implementation Java.

Preuves :

- https://github.com/advisories/GHSA-7gcm-g887-7qv7
- https://www.cve.org/CVERecord?id=CVE-2026-0994
- `mvn dependency:tree` confirme uniquement `com.google.protobuf:protobuf-java:4.29.6`.

Proposition de suppression strictement ciblee, a revoir et a autoriser avant activation :

```xml
<suppress>
  <cve>CVE-2026-0994</cve>
  <sha1>empreinte-de-protobuf-java-4.29.6-a-confirmer</sha1>
  <notes>Faux positif de langage/ecosysteme : l'avis officiel concerne protobuf Python ; le composant Java resolu est protobuf-java:4.29.6.</notes>
</suppress>
```

Ce bloc n'est pas active dans le depot.

### Swagger UI / DOMPurify

Les six rapports du run 49891385072 contiennent `swagger-ui-5.36.0.jar` dans les services equipes de Springdoc, mais ne remontent aucune CVE >= 7 pour Swagger UI dans ce run. Cela ne constitue pas une preuve de resolution du blocage DOMPurify connu : le WebJar contient toujours les ressources Swagger UI embarquees et le mapping Dependency-Check/RetireJS n'est pas identique a l'analyse precedente.

Le blocage DOMPurify reste donc ouvert. Aucune distribution alternative, repackage, override non officiel ou suppression de CVE n'a ete applique.

La correction SEC02 retire maintenant l'UI Swagger embarquee des cinq services concernes (`api-gateway`, `auth-service`, `medication-service`, `pharmacy-service` et `prescription-service`). Les POM utilisent `springdoc-openapi-starter-webmvc-api`. La generation `/v3/api-docs`, les endpoints metier et la securite existante sont conserves ; `/swagger-ui.html`, `/swagger-ui/index.html` et l'interface agregee du gateway ne sont plus fournis. Une UI externe peut consommer les documents OpenAPI.

Les deux suppressions strictement ciblees de `docs/security/owasp-suppressions-review.xml` sont activees dans le job SCA Maven apres approbation explicite du responsable securite (nom non documente). Elles concernent uniquement `protobuf-java:4.29.6/CVE-2026-0994` et `kotlin-stdlib-common:1.9.25/CVE-2026-53914`, avec reevaluation fixee au 2027-06-30. Aucune autre CVE n'est supprimee.

### Validation CI

- `PIPESTATUS[0]` est conserve apres chaque pipeline `mvn | tee`.
- Le retry du job backend est limite a `auth-service`, trois tentatives maximum.
- Le retry ne se declenche que sur 429, `Too Many Requests`, reset ou timeout reseau.
- Les erreurs de compilation, de test ou de couverture sont retournees immediatement.
- Le job SCA conserve son retry distinct de cinq tentatives uniquement pour HTTP 429.
- `git diff --check` : PASS.
