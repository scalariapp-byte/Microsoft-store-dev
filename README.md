# Microsoft Store Dev

Application de bureau (Windows, macOS, Linux) qui ouvre le tableau de bord développeur
Microsoft Store — [Partner Center](https://partner.microsoft.com/dashboard/home) — dans sa propre
fenêtre, et **garde le compte Microsoft connecté** entre deux lancements.

## Comment le compte est enregistré

- Session Chromium dédiée et persistante (`persist:msstore`) : cookies, localStorage et
  IndexedDB sont écrits dans le dossier de données de l'app
  (`%APPDATA%\Microsoft Store Dev` sous Windows).
- Les cookies de session des domaines Microsoft sont réécrits avec une expiration de 30 jours,
  sinon Chromium les supprime à la fermeture.
- Les cookies sont forcés sur disque avant de quitter.
- Le mot de passe n'est jamais stocké par l'app : seuls les jetons de session émis par Microsoft
  le sont. À la connexion, cochez **« Rester connecté »** : c'est ce qui rend la session longue.
- Menu **Fichier → Se déconnecter** efface tout.

Les liens hors Microsoft s'ouvrent dans le navigateur par défaut.

## Récupérer l'installateur Windows

Chaque push lance le workflow GitHub Actions **Build Windows app** :
onglet *Actions* → dernier run → artefact **Microsoft-Store-Dev-Windows** (zip contenant
l'installateur `Microsoft Store Dev Setup x.y.z.exe` et une version portable).

L'exécutable n'est pas signé : SmartScreen affichera « Windows a protégé votre ordinateur »
→ *Informations complémentaires* → *Exécuter quand même*.

## En local

```bash
npm install
npm start          # lancer
npm run dist:win   # construire l'installateur Windows dans dist/
```

Raccourcis : `Alt+←/→` précédent/suivant, `F5`/`Ctrl+R` recharger, `Alt+Début` accueil,
`Alt` affiche la barre de menus.
