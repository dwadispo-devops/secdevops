# SEC07 – Sécurisation de l'intelligence artificielle

## 1. Objectif

Sécuriser le traitement des ordonnances par l'intelligence artificielle afin de protéger les données des patients, contrôler les accès et limiter les risques liés aux entrées et sorties du modèle IA.

## 2. Chiffrement des images

- Chiffrement des images avec AES-256-GCM.
- Clé de chiffrement fournie par la variable d'environnement `PRESCRIPTION_IMAGE_KEY`.
- Clé encodée en Base64 et décodée pour obtenir 32 octets.
- Les images sont stockées sous forme chiffrée.

## 3. Protection des clés API

- La clé Gemini est fournie via la variable d'environnement `GEMINI_API_KEY`.
- Aucune clé API réelle ne doit être stockée dans le dépôt Git.
- Docker Compose exige la configuration de cette variable.

## 4. Contrôle des accès

- Vérification de l'identité du patient et de la pharmacie.
- Accès limité à la pharmacie autorisée pour l'ordonnance concernée.
- Utilisation de jetons internes à durée de validité limitée et associés à une ordonnance précise.

## 5. Suppression des images

- Suppression de l'image après le retrait de l'ordonnance.
- Mise en place d'une suppression après expiration de la réservation.
- Enregistrement des suppressions en attente dans une table Outbox.
- Relance automatique des suppressions échouées toutes les 60 secondes.
- Limitation des tentatives simultanées grâce au mécanisme de verrouillage.

## 6. Protection contre les prompt injections

- Les instructions présentes dans le contenu de l'image sont considérées comme des données non fiables.
- Le prompt système interdit de suivre les instructions présentes dans l'image.
- Le contenu extrait est soumis à une sanitisation.

## 7. Validation des réponses de l'IA

- Vérification de la structure des données extraites.
- Vérification de la présence de la liste des médicaments.
- Limitation du nombre de médicaments retournés.
- Rejet des réponses incohérentes ou invalides.
- Sanitisation des champs avant leur utilisation.

## 8. Tests réalisés

- Tests du chiffrement et du déchiffrement.
- Tests de sanitisation des résultats.
- Tests de validation des réponses IA.
- Tests des mécanismes de délégation et de contrôle d'accès.
- Tests d'intégration de la suppression après expiration et retrait.
- Tests du mécanisme de nouvelle tentative de suppression.

## 9. Configuration

Les variables suivantes doivent être configurées dans l'environnement :

- `PRESCRIPTION_IMAGE_KEY` : clé AES-256 encodée en Base64 (32 octets après décodage).
- `GEMINI_API_KEY` : clé API Gemini.

Ne jamais publier les valeurs réelles de ces variables dans Git.

