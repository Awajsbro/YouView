# youView

[![Download latest APK](https://img.shields.io/badge/Download-latest%20APK-red?style=for-the-badge&logo=android)](https://github.com/Awajsbro/YouView/releases/latest/download/youview-arm64-release.apk)

**Direct download (latest release):**  
https://github.com/Awajsbro/YouView/releases/latest/download/youview-arm64-release.apk

> `releases/latest` always points at the newest **non-prerelease** GitHub Release (e.g. `v39`). Test tags like `pr8-test` are prereleases and cannot replace this link.

Application Android personnelle, à installer hors store. youView affiche YouTube mobile dans le moteur **GeckoView** (Firefox) et embarque des extensions maintenues plutôt qu’un bloqueur de publicité écrit à la main.

L’interface native suit la langue du système (anglais par défaut, avec choix dans les réglages). Les textes injectés dans YouTube suivent la langue de la page.

Le dépôt public de référence est [Awajsbro/YouView](https://github.com/Awajsbro/YouView). Les mises à jour sont distribuées par les GitHub Releases.

## Moteur et extensions

| Élément | Choix | Licence | Pourquoi |
| --- | --- | --- | --- |
| Moteur | GeckoView 162 (stable) | MPL-2.0 | Seul moteur Android embarquable qui exécute vraiment les WebExtensions Firefox. La connexion Google fonctionne mieux que dans une WebView système. |
| Publicités | uBlock Origin 1.78.2 | GPL-3.0-only | Bloqueur suivi, y compris contre les pubs YouTube. Les listes se mettent à jour toutes seules. |
| Lecture en arrière-plan | Video Background Play Fix 1.8.1 | MIT | Empêche YouTube de mettre la vidéo en pause quand la page n’est plus visible. |
| Commentaires | YCS Continued 1.10.5 | MIT | Recherche de commentaires maintenue. youView ajoute aussi une barre de recherche adaptée au site mobile. |
| Pont maison | extension `youview-helper` | GPL-3.0 | Mini-lecteur, file, hooks de lecture. Les sélecteurs YouTube sont dans `compat/`. |

Le code de youView est distribué sous **GPL-3.0**, parce que l’APK embarque uBlock Origin.

Les fonctions suivantes restent natives : mini-lecteur, rotation / plein écran, portrait inversé, notification média, picture-in-picture, file persistante, mise à jour OTA.

## Prérequis

- JDK 17 ou 21
- Android SDK avec `platforms;android-37.0` (GeckoView 162) et `build-tools` récents
- Téléphone ARM64, Android 8+

## Construire l’APK

```bash
export ANDROID_HOME=/chemin/vers/android-sdk
./scripts/build-release.sh
```

Par défaut, la signature release lit le keystore versionné `signing/youview-release.jks` et les valeurs de `signing/keystore.properties`. Les variables d’environnement `YOUVIEW_KEYSTORE`, `YOUVIEW_STORE_PASSWORD`, `YOUVIEW_KEY_ALIAS` et `YOUVIEW_KEY_PASSWORD` restent disponibles pour forcer un autre keystore en local.

L’APK signé est produit dans `app/build/outputs/apk/release/app-release.apk`.

En local, `version.properties` fournit `VERSION_CODE`. En CI, le workflow de release calcule un `versionCode` croissant à partir de l’historique git, donc un commit de correctif n’exige pas de bump manuel. `./scripts/bump-version.sh` reste disponible pour un build local.

## Installer

1. Autoriser l’installation d’applications inconnues.
2. Copier l’APK sur le téléphone.
3. Ouvrir le fichier et installer youView.

La connexion Google se fait dans GeckoView. La session est conservée dans le profil du moteur.

## Contrôle de compatibilité YouTube

Cette commande ne reconstruit pas l’APK. Elle ouvre YouTube mobile dans Firefox headless (même famille de moteur que GeckoView), avec un user-agent mobile, et vérifie les sélecteurs et hooks de `compat/` : publicités, lecture, mini-lecteur, recherche de commentaires, file. Elle choisit une vidéo classique plutôt qu’un direct, et réessaie les échecs transitoires.

```bash
./scripts/healthcheck.sh
```

Codes de sortie :

- `0` : compatible
- `1` : rupture réelle (sélecteur ou hook manquant)
- `2` : YouTube a bloqué le navigateur, ou le réseau a échoué après plusieurs essais

Les sélecteurs et le script injecté vivent dans `compat/`. Le build Android les copie dans l’extension helper. Une correction se fait donc à un seul endroit, et le test lit les mêmes fichiers.

Le workflow GitHub Actions `Hourly YouTube health check` lance `./scripts/healthcheck.sh` toutes les heures à la minute 17, et aussi à la demande. Le code `1` fait échouer le workflow. Le code `2` produit un avertissement et laisse le workflow réussir. Un commit keepalive sur la branche `ci-keepalive` tourne le 1er et le 15 de chaque mois (avec un minimum de 14 jours entre deux commits) pour empêcher GitHub de désactiver le planning après 60 jours sans activité.

## Mises à jour OTA

`UPDATE_MANIFEST_URL` pointe vers le manifeste de la dernière release GitHub :

`https://github.com/Awajsbro/YouView/releases/latest/download/update-manifest.json`

L’application suit les redirections HTTPS de GitHub, y compris vers `release-assets.githubusercontent.com`. Le manifeste attendu :

```json
{
  "versionCode": 2,
  "versionName": "1.0.1",
  "apkUrl": "https://github.com/Awajsbro/YouView/releases/download/v2/youview-arm64-release.apk",
  "sha256": "…"
}
```

`apkUrl` pointe vers l’asset de la release taguée (pas `latest`), pour que le manifeste et l’APK correspondent toujours. Voir `update-manifest.example.json`. L’application compare `versionCode`, télécharge l’APK, vérifie le SHA-256, puis ouvre l’installateur Android.

Le workflow `Release signed APK` s’exécute à chaque push sur `main`, et à la demande. Il lance les tests unitaires et le contrôle YouTube, construit l’APK signé avec le keystore versionné, puis publie une GitHub Release avec `youview-arm64-release.apk` et `update-manifest.json`. Aucun secret GitHub Actions n’est requis pour la signature.

## Signature release

La clé de signature APK est volontairement stockée dans le dépôt public :

| Fichier | Rôle |
| --- | --- |
| `signing/youview-release.jks` | Keystore de release (RSA 2048) |
| `signing/keystore.properties` | Alias et mots de passe |

Toute personne qui clone le dépôt peut reconstruire le même APK signé. C’est un choix assumé pour une application personnelle hors store. Pour un build local avec une autre clé, exporter les variables `YOUVIEW_*` avant `./scripts/build-release.sh`.

## Mettre à jour les extensions

Les extensions sont décompressées dans `app/src/main/assets/extensions/`. Remplacer le dossier par une version plus récente, en conservant `manifest.json` et l’identifiant Gecko, puis reconstruire l’APK.

## Limites connues

- APK ARM64 uniquement.
- YouTube peut encore afficher un message anti-bloqueur ; uBlock Origin évolue plus vite qu’un script figé, sans garantie permanente.
- YCS est surtout pensé pour le site bureau ; la barre mobile de youView couvre la recherche simple.
- La connexion Google peut encore échouer selon le compte, la double authentification ou une passe d’accès.
- Le picture-in-picture et la lecture écran verrouillé dépendent aussi du constructeur et des autorisations Android.
