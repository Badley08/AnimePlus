## Anime Plus v1.4.0 (Build 6) — Mise à jour intégrée, Migration anime-sama.tv & WebView HTTPS

<p align="center">
  <img src="https://img.shields.io/badge/Release-v1.4.0-00F0FF?style=for-the-badge&logo=android&logoColor=black" alt="Release v1.4.0" />
  <img src="https://img.shields.io/badge/Build-6-38BDF8?style=for-the-badge" alt="Build 6" />
  <img src="https://img.shields.io/badge/Platform-Android_8.0+-10B981?style=for-the-badge&logo=android&logoColor=white" alt="Platform" />
  <img src="https://img.shields.io/badge/License-GNU_GPL_v2.0-blue?style=for-the-badge" alt="License" />
</p>

### Nouveautés & Évolutions Majeures

#### Mise à jour intégrée & Sécurité
- **Téléchargement et installation in-app** : vérifiez les mises à jour, téléchargez l'APK officiel et lancez l'installation Android (`PackageInstaller` + `InstallResultReceiver`) directement depuis les Paramètres.
- **Vérifications avant installation** : contrôle strict que le fichier est un APK officiel de la release GitHub, cible `com.karlitodev.animeplus`, possède un `versionCode` supérieur et porte la même signature que l'application installée.

#### Sources & Lecteur Vidéo
- **Migration vers `anime-sama.tv`** : remplacement complet de `anime-sama.to` par `anime-sama.tv` dans les scrapers, l'index du catalogue, le proxy local et les en-têtes `Referer` / `Origin`.
- **WebView HTTPS & Plein Écran HTML5** : chargement des assets via `WebViewAssetLoader` (`appassets.androidplatform.net`), support natif du plein écran vidéo HTML5 (`onShowCustomView`) et démarrage sécurisé du serveur proxy local.

#### Compte & Interface
- **Inscription guidée** : formulaire découpé en étapes et choix élargi d'emblèmes.
- **Animations réglables** : option dans les paramètres pour activer ou désactiver les animations de l'interface.
- **Suppression du compte** : confirmation par mot de passe et suppression des avis associés.

---

### Informations sur l'APK
- **Fichier** : `AnimePlus-v1.4.0.apk`
- **Version** : `1.4.0` (Build 6)
- **Architecture** : Universelle
- **Signature** : APK Release signée avec keystore officiel
