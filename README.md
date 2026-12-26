# Walk for Me

Application Android de position fictive : un point fixe ou un trajet à pied, avec arrivée et retour en voiture par la route.

Chaque envoi sur la branche `dev` compile l'app et la publie dans la release `dev-build`. Le bouton « Vérifier les mises à jour » lit cette release : le dépôt doit donc être **public**.

Secrets nécessaires (Settings > Secrets and variables > Actions) : `ANDROID_KEYSTORE_BASE64` et `ANDROID_KEY_PASSWORD`.
