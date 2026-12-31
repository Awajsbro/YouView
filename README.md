# youView

[![Download latest APK](https://img.shields.io/badge/Download-latest%20APK-red?style=for-the-badge&logo=android)](https://github.com/Awajsbro/YouView/releases/latest/download/youview-arm64-release.apk)

**Direct download (latest release):**  
https://github.com/Awajsbro/YouView/releases/latest/download/youview-arm64-release.apk

> `releases/latest` always points at the newest **non-prerelease** GitHub Release (e.g. `v39`). Test tags like `pr8-test` are prereleases and cannot replace this link.

Application Android personnelle, à installer hors store. youView affiche YouTube mobile dans le moteur **GeckoView** (Firefox) et embarque des extensions maintenues plutôt qu’un bloqueur de publicité écrit à la main.

L’interface native suit la langue du système (anglais par défaut, avec choix dans les réglages). Les textes injectés dans YouTube suivent la langue de la page.

Le dépôt public de référence est [Awajsbro/YouView](https://github.com/Awajsbro/YouView). Les mises à jour sont distribuées par les GitHub Releases.

**Identifiant Android (applicationId) :** `io.github.awajsbro.youview`  
(Le namespace Kotlin reste `app.youview`.)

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

## Construire l’APK de release

La signature release utilise le secret GitHub Actions `YOUVIEW_SIGNING_BUNDLE` (`<motDePasseHex>:<PKCS12 en base64>`, alias `youview`). En local, exporter le même secret, ou un chemin de keystore privé :

```bash
export ANDROID_HOME=/chemin/vers/android-sdk
export YOUVIEW_SIGNING_BUNDLE='…'   # ou YOUVIEW_KEYSTORE + mots de passe
./scripts/build-release.sh
```

Le script refuse de produire un APK release sans ces variables. L’empreinte SHA-256 attendue du certificat est dans `release-cert-sha256.txt` ; le build échoue si le signataire de l’APK diffère.

L’APK signé est produit dans `app/build/outputs/apk/arm64/release/app-arm64-release.apk`.

En local, `version.properties` fournit `VERSION_CODE`. En CI, le workflow de release calcule un `versionCode` croissant à partir de l’historique git et fixe `versionName` à `1.0.<versionCode>` (visible dans Paramètres → À propos), donc un commit de correctif n’exige pas de bump manuel. `./scripts/bump-version.sh` reste disponible pour un build local.

## Construire un APK de test (émulateur / hooks)

Aucun secret de release n’est requis. L’APK est signé avec la clé debug Android, `applicationId` = `io.github.awajsbro.youview.debug`, hooks de test activés :

```bash
./scripts/build-test-apk.sh           # arm64 (défaut ; appareil / émulateur arm64)
./scripts/build-test-apk.sh x86_64    # x86_64 (CI emulator-smoke)
```

Voir aussi `AGENTS.md` pour les agents / CI.

## Installer

1. Autoriser l’installation d’applications inconnues.
2. Copier l’APK sur le téléphone.
3. Ouvrir le fichier et installer youView.

Si une ancienne version `app.youview` est encore installée (ancienne clé publique), la désinstaller d’abord : le nouvel `applicationId` s’installe à côté, mais la session / les données ne sont pas reprises automatiquement.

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

`apkUrl` pointe vers l’asset de la release taguée (pas `latest`), pour que le manifeste et l’APK correspondent toujours. Voir `update-manifest.example.json`. L’application compare `versionCode`, télécharge l’APK, vérifie le SHA-256, **puis vérifie que le package et le certificat de signature correspondent à l’application installée**, avant d’ouvrir l’installateur Android.

Le workflow `Release signed APK` s’exécute à chaque push sur `main`, et à la demande. Il lance les tests unitaires et le contrôle YouTube, construit l’APK signé avec `YOUVIEW_SIGNING_BUNDLE`, contrôle l’empreinte du certificat, puis publie une GitHub Release avec `youview-arm64-release.apk` et `update-manifest.json`.

## Signature release

La clé de signature **n’est plus** dans le dépôt (l’ancienne clé publique sous `signing/` est retirée ; pas de rotation v3 / lineage depuis cette clé).

| Élément | Rôle |
| --- | --- |
| Secret `YOUVIEW_SIGNING_BUNDLE` | `<hexPassword>:<base64 PKCS12>`, alias `youview` |
| `release-cert-sha256.txt` | Empreinte SHA-256 publique attendue du certificat |
| Workflow `Verify signing secret` | `workflow_dispatch` : décode le secret et vérifie l’empreinte, sans publier |

Pour vérifier le secret après l’avoir ajouté dans les réglages du dépôt :

1. Actions → **Verify signing secret** → Run workflow  
2. Ou en local : `export YOUVIEW_SIGNING_BUNDLE='…'` puis `./scripts/verify-signing-bundle.sh`

## Mettre à jour les extensions

Les extensions sont décompressées dans `app/src/main/assets/extensions/`. Remplacer le dossier par une version plus récente, en conservant `manifest.json` et l’identifiant Gecko, puis reconstruire l’APK.

## Limites connues

- APK ARM64 uniquement (release).
- YouTube peut encore afficher un message anti-bloqueur ; uBlock Origin évolue plus vite qu’un script figé, sans garantie permanente.
- YCS est surtout pensé pour le site bureau ; la barre mobile de youView couvre la recherche simple.
- La connexion Google peut encore échouer selon le compte, la double authentification ou une passe d’accès.
- Le picture-in-picture et la lecture écran verrouillé dépendent aussi du constructeur et des autorisations Android.
