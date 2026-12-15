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
