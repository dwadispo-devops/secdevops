# SEC08 – Rapport de sécurité et correction des vulnérabilités

**Date :** 20 décembre 2026  
**Projet :** DwaDispo / MédiDispo

## 1. Objectif et périmètre

SEC08 vise à consolider l'analyse de sécurité du projet et à corriger les vulnérabilités identifiées.

Les contrôles portent sur :
- Les dépendances Java/Maven et JavaScript/npm.
- Les Dockerfiles et fichiers Docker Compose.
- La configuration CI/CD GitHub Actions.
- La gestion des secrets et paramètres sensibles.
- Les configurations backend et frontend examinées.
- Les résultats des travaux SAST, SCA et DAST déjà documentés dans SEC01, SEC02 et SEC05.

## 2. Analyse des dépendances

### Backend – Maven

Les six services Maven ont été analysés avec OWASP Dependency-Check 13.1.0.

Corrections réalisées :
- Mise à jour de Spring Cloud de 2025.1.3 vers 2025.1.5 dans l'API Gateway.
- Mise à niveau de Apache HttpClient vers 4.5.14.
- Mise à niveau de Commons JXPath vers 1.4.0.
- Mise à niveau de Apache POI de 5.3.0 vers 5.4.0 dans Medication Service.

Alertes restant à examiner :
- Kafka Clients 4.2.2 : CVE-2026-41115.
- Kotlin stdlib common 1.9.25 : CVE-2026-53914 et CVE-2020-29582.
- PDFBox 3.0.5 : CVE-2026-33929.

Ces alertes nécessitent une vérification de leur applicabilité réelle aux composants utilisés avant toute mise à jour ou suppression de dépendance.

Le scan de Medication Service a indiqué zéro dépendance vulnérable et zéro vulnérabilité après correction. Les résultats des autres services doivent être confirmés à partir de leurs rapports finaux conservés.

**Limite :** l'analyseur Sonatype OSS Index n'était pas activé faute d'identifiants. L'analyse s'est appuyée sur les autres analyseurs disponibles, notamment NVD.

### Frontend – npm

Le dernier rapport `npm audit` examiné indique zéro vulnérabilité pour les dépendances frontend analysées.

Ce résultat concerne le frontend et ne signifie pas que toutes les dépendances du projet sont exemptes de vulnérabilités.

## 3. Sécurité des conteneurs Docker

Les sept Dockerfiles examinés utilisent des builds multi-stage.

Points positifs :
- Séparation entre les étapes de compilation et d'exécution.
- Utilisation d'utilisateurs non privilégiés pour les services Java.
- Utilisation de l'image `nginx-unprivileged` pour le frontend.
- Absence de configuration `privileged` détectée dans les extraits examinés.

Point à surveiller :
- Dans la configuration locale SEC06, le service Nginx HTTPS utilise temporairement l'utilisateur root pour lire la clé TLS montée en lecture seule. Les workers restent exécutés sous l'utilisateur Nginx. Cette exception est limitée à l'environnement local et ne doit pas être reprise telle quelle en production.

## 4. Configuration Docker Compose et Kafka

L'examen des fichiers Compose montre que Kafka utilise le protocole PLAINTEXT.

Aucune configuration SASL, TLS ou ACL n'a été identifiée dans les paramètres examinés.

Kafka n'est pas directement publié sur les ports de l'hôte dans le fichier Compose principal. Cela limite son exposition, mais ne remplace pas une authentification et un chiffrement adaptés à un environnement de production.

**Recommandation :** activer TLS, l'authentification et les ACL Kafka avant tout déploiement en production.

## 5. Sécurité du pipeline CI/CD

L'examen de `.github/workflows/ci.yml` a relevé les bonnes pratiques suivantes :
- Permissions globales définies à `permissions: {}`.
- Permissions des jobs limitées, notamment à `contents: read`.
- Utilisation de GitHub Secrets pour les identifiants DockerHub, SonarQube, NVD et la clé privée de la GitHub App.
- Absence de `pull_request_target` et de `write-all` dans les résultats de recherche.
- Déploiement staging conditionné à un push sur `develop` et à l'activation explicite du staging.

Le job de déploiement utilise un token temporaire GitHub App, limité au dépôt de déploiement `secdevops-deploiement`.

## 6. Gestion des secrets

Les fichiers de configuration examinés externalisent les paramètres sensibles :

- `DB_PASSWORD` pour les mots de passe de bases de données.
- `JWT_SECRET` pour les secrets JWT.
- `INTERNAL_API_TOKEN` pour le token interne.
- `GEMINI_API_KEY` pour la clé API Gemini.

Un mot de passe par défaut `postgres` a été identifié dans le fichier de configuration du template `_template`. Il doit être remplacé par une variable d'environnement et la modification doit être vérifiée avant validation.

Les occurrences dans les composants de connexion frontend et les tests correspondent notamment à des champs de formulaire et des données de test ; elles ne constituent pas automatiquement des secrets exposés.

## 7. Limites de l'audit

Les recherches automatisées et inspections ciblées ne remplacent pas un audit manuel exhaustif de l'ensemble du code source.

Les résultats présentés doivent être interprétés selon les périmètres réellement analysés. Les alertes restantes doivent être qualifiées avant d'être considérées comme des vulnérabilités exploitables ou comme des faux positifs.

Les contrôles SAST, SCA et DAST détaillés sont référencés dans SEC01, SEC02 et SEC05 afin d'éviter les doublons.

## 8. Conclusion

SEC08 a permis de corriger plusieurs dépendances vulnérables, de vérifier la configuration des conteneurs, d'examiner les permissions CI/CD et de contrôler l'externalisation des secrets.

Des améliorations restent nécessaires avant une mise en production, notamment la sécurisation de Kafka, la qualification des alertes Maven restantes et la vérification du fichier de configuration du template.

**SEC08 constitue une consolidation des contrôles et corrections réalisés ; il ne représente pas une certification d'absence totale de vulnérabilités.**