# youView

Application Android personnelle, à installer hors store. youView affiche YouTube mobile dans le moteur **GeckoView** (Firefox) et embarque des extensions maintenues plutôt qu’un bloqueur de publicité écrit à la main.

L’interface de l’application est en français.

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
# La signature release lit uniquement l’environnement, jamais un fichier versionné.
export YOUVIEW_KEYSTORE=/chemin/vers/youview-release.jks
export YOUVIEW_STORE_PASSWORD='…'
export YOUVIEW_KEY_ALIAS=youview
export YOUVIEW_KEY_PASSWORD='…'
./scripts/build-release.sh
```

L’APK signé est produit dans `app/build/outputs/apk/release/app-release.apk`.

Pour créer un keystore local (ne pas le committer) :

```bash
keytool -genkeypair -keystore youview-release.jks -alias youview -keyalg RSA -keysize 2048 -validity 10000
```

`version.properties` contient `VERSION_CODE`, qui doit augmenter à chaque publication. `./scripts/bump-version.sh` l’incrémente.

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

## Mises à jour OTA

Renseigner `UPDATE_MANIFEST_URL` dans `version.properties`, ou la variable `YOUVIEW_UPDATE_MANIFEST_URL`. Le manifeste attendu :

```json
{
  "versionCode": 2,
  "versionName": "1.0.1",
  "apkUrl": "https://exemple.test/youview.apk",
  "sha256": "…"
}
```

Voir `update-manifest.example.json`. L’application compare `versionCode`, télécharge l’APK, vérifie le SHA-256, puis ouvre l’installateur Android.

Tant que l’URL du manifeste est vide, la vérification automatique ne fait rien. L’hébergement du manifeste et de l’APK reste à brancher.

## Mettre à jour les extensions

Les extensions sont décompressées dans `app/src/main/assets/extensions/`. Remplacer le dossier par une version plus récente, en conservant `manifest.json` et l’identifiant Gecko, puis reconstruire l’APK.

## Limites connues

- APK ARM64 uniquement.
- YouTube peut encore afficher un message anti-bloqueur ; uBlock Origin évolue plus vite qu’un script figé, sans garantie permanente.
- YCS est surtout pensé pour le site bureau ; la barre mobile de youView couvre la recherche simple.
- La connexion Google peut encore échouer selon le compte, la double authentification ou une passe d’accès.
- Le picture-in-picture et la lecture écran verrouillé dépendent aussi du constructeur et des autorisations Android.
