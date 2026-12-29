# youView

Application Android personnelle, à installer hors store. youView affiche YouTube mobile dans le moteur **GeckoView** (Firefox) et embarque des extensions maintenues plutôt qu’un bloqueur de publicité écrit à la main.

L’interface de l’application est en français.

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

Le workflow GitHub Actions `Hourly YouTube health check` lance `./scripts/healthcheck.sh` toutes les heures à la minute 17, et aussi à la demande. Le code `1` fait échouer le workflow. Le code `2` produit un avertissement et laisse le workflow réussir. Un commit horaire sur la branche `ci-keepalive` empêche GitHub de désactiver le planning après 60 jours sans activité.

## Mises à jour OTA

`UPDATE_MANIFEST_URL` pointe vers le manifeste de la dernière release GitHub :

`https://github.com/Awajsbro/YouView/releases/latest/download/update-manifest.json`

L’application suit les redirections HTTPS de GitHub, y compris vers `release-assets.githubusercontent.com`. Le manifeste attendu :

```json
{
  "versionCode": 2,
  "versionName": "1.0.1",
  "apkUrl": "https://github.com/Awajsbro/YouView/releases/latest/download/youview-arm64-release.apk",
  "sha256": "…"
}
```

Voir `update-manifest.example.json`. L’application compare `versionCode`, télécharge l’APK, vérifie le SHA-256, puis ouvre l’installateur Android.

Le workflow `Release signed APK` s’exécute à chaque push sur `main`, et à la demande. Il lance les tests unitaires et le contrôle YouTube, construit l’APK signé, puis publie une GitHub Release avec `youview-arm64-release.apk` et `update-manifest.json`.

## Secrets GitHub Actions

Créer exactement ces quatre secrets dans le dépôt `Awajsbro/YouView`. Ne jamais committer le keystore, sa version base64, ni les mots de passe.

| Secret | Contenu |
| --- | --- |
| `YOUVIEW_KEYSTORE_BASE64` | Keystore de release encodé en base64 |
| `YOUVIEW_STORE_PASSWORD` | Mot de passe du keystore |
| `YOUVIEW_KEY_ALIAS` | Alias de la clé, par exemple `youview` |
| `YOUVIEW_KEY_PASSWORD` | Mot de passe de la clé |

Si l’un de ces secrets manque, le workflow de release s’arrête et ne publie pas d’APK.

Générer le keystore, puis enregistrer les secrets avec GitHub CLI :

```bash
keytool -genkeypair -keystore youview-release.jks -alias youview -keyalg RSA -keysize 2048 -validity 10000 -storetype JKS

# Encoder le keystore sans retour à la ligne.
base64 -w 0 youview-release.jks > youview-release.jks.b64

gh secret set YOUVIEW_KEYSTORE_BASE64 --repo Awajsbro/YouView < youview-release.jks.b64
gh secret set YOUVIEW_STORE_PASSWORD --repo Awajsbro/YouView
gh secret set YOUVIEW_KEY_ALIAS --repo Awajsbro/YouView
gh secret set YOUVIEW_KEY_PASSWORD --repo Awajsbro/YouView
```

Les trois dernières commandes demandent la valeur de façon interactive. Conserver le fichier `youview-release.jks` hors du dépôt : toutes les mises à jour doivent être signées avec la même clé.

Sur macOS, remplacer `base64 -w 0` par `base64 -b 0` ou `base64 < youview-release.jks | tr -d '\n'`.

## Mettre à jour les extensions

Les extensions sont décompressées dans `app/src/main/assets/extensions/`. Remplacer le dossier par une version plus récente, en conservant `manifest.json` et l’identifiant Gecko, puis reconstruire l’APK.

## Limites connues

- APK ARM64 uniquement.
- YouTube peut encore afficher un message anti-bloqueur ; uBlock Origin évolue plus vite qu’un script figé, sans garantie permanente.
- YCS est surtout pensé pour le site bureau ; la barre mobile de youView couvre la recherche simple.
- La connexion Google peut encore échouer selon le compte, la double authentification ou une passe d’accès.
- Le picture-in-picture et la lecture écran verrouillé dépendent aussi du constructeur et des autorisations Android.
