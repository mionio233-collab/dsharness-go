<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-Hant.md">繁體中文</a> · <a href="README.en.md">English</a> · <a href="README.ja.md">日本語</a> · <a href="README.ko.md">한국어</a> · <a href="README.es.md">Español</a> · <b>Français</b>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/en/dark.webp">
  <img src="assets/readme/en/hero.webp" width="100%" alt="DSHarness Go sur iPhone, affichant l’écran d’accueil de discussion en français et la galerie de plugins">
</picture>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  Emportez DeepSeek Harness sur votre iPhone. Discutez vos idées à voix haute, dérivez des équations en LaTeX ou reprenez un projet lancé sur votre ordinateur.
</p>

<a id="download"></a>
<p align="center">
  <b><a href="https://apps.apple.com/app/id6852107321">App Store ↗</a>　 ·　 <a href="https://testflight.apple.com/join/v1gJrgH4">Rejoindre TestFlight ↗</a></b>
</p>
<p align="center">
  <sub>iOS 18+ · Liquid Glass natif sur iOS 26　｜　<a href="https://github.com/mionio233-collab/dsharness-go/releases">Versions et IPA</a>　｜　<a href="https://dsharnessgo.top/">Site officiel</a>　｜　<a href="CHANGELOG.md">Journal des modifications</a></sub>
</p>

<p align="center">
  <a href="#live">Voix en direct</a>　·　<a href="#math">LaTeX</a>　·　<a href="#reasoning">Réflexion</a>　·　<a href="#desktop">Lien PC</a>　·　<a href="#tasks">Atelier</a>　·　<a href="#glass">Thèmes et plugins</a>
</p>

> **Première visite ?** Configurez DeepSeek, OpenAI, Anthropic ou un fournisseur compatible pour commencer à discuter. Pour poursuivre une session depuis votre ordinateur, consultez [connexion ordinateur](#desktop).

<a id="live"></a>

## Voix en direct

<p align="center">
  <img src="assets/readme/en/voice.webp" width="100%" alt="Réglages Voix en direct et timbres, packs vocaux neuronaux locaux et galerie de voix sur iPhone">
</p>

Touchez l’onde sonore dans **Discussion**. Demandez « Samedi est-il un bon jour pour une randonnée ? ». Pendant la réponse, interrompez naturellement : « Finalement dimanche matin, près du métro. » L’application cesse de parler pour écouter votre nouvelle demande. Pour dicter, maintenez le micro appuyé et glissez vers le haut pour annuler.

- **Interruption fluide.** La conversation full-duplex lit les réponses phrase par phrase. Choisissez **Standard** sur haut-parleur, **Sensible** avec écouteurs ou **Tactile uniquement**.
- **Passez librement de la voix au clavier.** Coupez le micro pour saisir du texte ou ajouter une photo. Activez la synchronisation texte-voix, les sons discrets de session et **Lecture auto des réponses**. Changez de modèle ou de timbre en cours de route ; la **Discussion temporaire** ne conserve aucun historique.
- **Choisissez votre timbre.** Écoutez des voix prédéfinies, ajustez le débit et le ton, enregistrez et transcrivez un échantillon ou décrivez une voix par texte. Ne clonez que votre propre voix ou une voix autorisée.
- **Modèle dédié à la voix.** Privilégiez automatiquement un modèle Flash rapide parmi vos fournisseurs configurés, épinglez un modèle ou suivez la discussion active sans modifier vos paramètres de réflexion principaux.

### Météo, lieux et itinéraires en direct

<p align="center">
  <a href="assets/readme/en/live-weather.webp"><img src="assets/readme/en/live-weather.webp" width="31%" alt="Carte météo en direct avec température actuelle, probabilité de pluie et prévisions horaires"></a>
  <a href="assets/readme/en/live-places.webp"><img src="assets/readme/en/live-places.webp" width="31%" alt="Recommandations de cafés à Shanghai avec aperçus cartographiques"></a>
  <a href="assets/readme/en/live-address.webp"><img src="assets/readme/en/live-address.webp" width="31%" alt="Adresse postale, applications de cartes et bouton Copier l’adresse sur iPhone"></a>
</p>

**Consultez la météo.** Demandez la météo pour afficher les conditions actuelles, minimales/maximales et prévisions heure par heure en basculant entre **Temp.**, **Pluie** et **Vent**.

**Trouvez une adresse.** Demandez les meilleurs coffee shops à Shanghai, puis touchez une fiche pour afficher son adresse, la copier ou lancer l’itinéraire dans Amap, Baidu, Tencent, Google Maps ou Plans d’Apple.

<sub>Touchez une capture pour l’agrandir. Captures réalisées sur un iPhone physique sous v1.3.2 avec Apple WeatherKit et MapKit. La compilation depuis les sources nécessite le droit WeatherKit pour les cartes météo natives.</sub>

### Téléchargez uniquement les packs vocaux utiles

| Moteur local | Rôle sur iPhone | Taille |
| --- | --- | ---: |
| **SenseVoice Small** | Reconnaissance mandarin, cantonais, anglais, japonais et coréen (direct et dictée) | ~228 Mo |
| **Kokoro** | 103 voix chinoises et anglaises pour réponses en direct, écoutes et lecture | ~177 Mo |
| **ZipVoice** | Clonage local chinois/anglais depuis un audio de référence, sans entraînement | ~187 Mo |
| **OmniVoice Q4 / Q8** | Synthèse multilingue accélérée par Metal, clonage et conception vocale par texte (poids réservés à un usage non commercial) | 659 Mo / 1,39 Go |

Dans **Réglages → Voix en direct et timbres**, choisissez Hugging Face ou un miroir, reprenez un téléchargement ou supprimez un pack. **Aucune clé API vocale n’est requise pour la reconnaissance et la synthèse locales.** L’accès réseau pour les réponses dépend du modèle choisi ; les services cloud, la météo et la recherche de lieux nécessitent une connexion.

<details>
<summary><b>Captures des réglages vocaux sur iPhone, latence et contrôle d’écho</b></summary>

<p align="center">
  <img src="assets/readme/en/voices.webp" width="31%" alt="Packs vocaux neuronaux locaux sur iPhone">
  <img src="assets/readme/en/tones1.webp" width="31%" alt="Galerie de voix et réglage du ton conversationnel sur iPhone">
  <img src="assets/readme/en/tones2.webp" width="31%" alt="Débit, synchronisation texte-audio, sons discrets et sensibilité d’interruption sur iPhone">
</p>

- **Détection de fin de phrase** ramenée de 0,88 s à 0,52 s, et jusqu’à 0,34 s après une ponctuation finale. OmniVoice préchauffe Metal pour réduire l’attente avant la première syllabe (indépendamment du temps de réponse du modèle).
- **Mode haut-parleur** associe annulation d’écho matérielle, atténuation brève et vérification de transcription pour éviter les auto-interruptions.
- **Autres moteurs** : SiliconFlow CosyVoice2 / IndexTTS2, Fish Audio, Fish Speech auto-hébergé, MiniMax et API compatibles OpenAI, avec clé dédiée, réutilisation du fournisseur ou voix système en secours. Vérifiez vos droits avant d’envoyer un échantillon dans le cloud.
- **Compilation depuis les sources ?** Suivez les [instructions des frameworks vocaux natifs](iosApp/README.md). Sans ces frameworks, la voix système reste disponible.

</details>

<a id="math"></a>

## Symboles mathématiques et LaTeX

<p align="center">
  <img src="assets/readme/en/math.webp" width="100%" alt="Aperçu en direct de l’intégrale gaussienne et validation en pièce jointe sur iPhone">
</p>

1. **Saisir ou coller.** Touchez `ƒx` pour insérer fractions, racines, exposants, indices, intégrales, sommes, limites et fonctions par morceaux. Insérez `±`, `α`, `π`, `≤`, `≥` et `→` directement ou collez un bloc LaTeX.
2. **Valider.** Vérifiez l’aperçu en direct puis touchez **Valider la formule**. L’équation devient une vignette jointe qui libère la zone de saisie pour demander « Pourquoi cette intégrale vaut-elle la moitié de √π ? ». Le modèle reçoit le LaTeX complet.
3. **Lire.** Les formules en ligne suivent le texte et les longues équations défilent horizontalement. La composition native hors ligne couvre la saisie, les bulles, les réponses et les tableaux (matrices, vecteurs, coefficients binomiaux et fractions multilignes).

**Essayez de coller ceci**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

Le nouvel analyseur reconnaît le LaTeX multiligne brut et évite de confondre les chemins de fichiers avec des formules. Les tableaux Markdown adaptent les longues cellules, défilent dans une zone bornée, figent l’en-tête et la première colonne, et se copient en CSV ou Markdown.

<a id="reasoning"></a>

## Cinq niveaux de réflexion et curseur étoilé

<p align="center">
  <a href="assets/readme/en/reason.webp"><img src="assets/readme/en/reason.webp" width="100%" alt="Panneau Niveau de réflexion sur Élevé avec Accélération éclair activée sur iPhone"></a>
</p>

Touchez le nom du modèle et ouvrez **Niveau de réflexion**. Glissez entre **Désact., Faible, Moyen, Élevé et Ultra** : optez pour un niveau bas pour une reformulation rapide et glissez vers la droite pour une démonstration en plusieurs étapes.

Choisissez **Ultra** ou activez l’**éclair** (**Accélération éclair**) pour illuminer la piste d’un dégradé bleu-violet parsemé d’étoiles filantes. La flèche de réinitialisation revient à **Moyen** sans accélération. Les paramètres pris en charge varient selon le modèle.

<details>
<summary><b>Comparer le menu des modèles, le curseur standard et l’effet étoilé sur iPhone</b></summary>

<p align="center">
  <a href="assets/readme/en/models.webp"><img src="assets/readme/en/models.webp" width="31%" alt="Accès au Niveau de réflexion dans le menu des modèles"></a>
  <a href="assets/readme/en/standard.webp"><img src="assets/readme/en/standard.webp" width="31%" alt="Niveau Élevé sans Accélération éclair"></a>
  <a href="assets/readme/en/stars.webp"><img src="assets/readme/en/stars.webp" width="31%" alt="Niveau Élevé avec Accélération éclair"></a>
</p>

</details>

<a id="desktop"></a>

## Connexion ordinateur

<p align="center">
  <a href="assets/readme/en/desktop.webp"><img src="assets/readme/en/desktop.webp" width="100%" alt="Panneau de scan QR LAN et saisie de clé d’appairage sur iPhone à côté du schéma de connexion"></a>
</p>

Quittez votre bureau pendant qu’une tâche tourne. Sur iPhone, suivez l’avancement, ajoutez des consignes, répondez aux questions des outils, approuvez les actions et recevez les fichiers générés.

1. Installez [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16) sur votre ordinateur via la commande ci-dessous.
2. Ouvrez **Connecter l’ordinateur** depuis le tiroir latéral de l’iPhone. Avec le même compte, sélectionnez un ordinateur en ligne via le relais.
3. Sur le même réseau local, dépliez **Autre : QR LAN ou coller la clé** pour scanner le QR code affiché sur l’ordinateur ou coller le lien/la clé d’appairage.

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

Le plugin desktop `0.6.4-desktop.16` prend en charge DSH 0.3, React 19, les `questions` interactives et un panneau Liquid Glass.

<a id="tasks"></a>

## Atelier et automatisations

<p align="center">
  <a href="assets/readme/en/workspace.webp"><img src="assets/readme/en/workspace.webp" width="100%" alt="Planification quotidienne et autorisations d’outils dans Nouvelle automatisation à côté de l’Atelier iPhone"></a>
</p>

**Un bilan matinal quotidien**　Ouvrez **Planifié** dans le panneau latéral et créez une **Nouvelle automatisation** : « Résume l’avancement d’hier et liste trois suivis prioritaires pour aujourd’hui. » Choisissez le modèle, l’espace d’archivage et l’horaire, puis autorisez séparément l’écriture de fichiers, l’accès web et la génération d’images.

**Déclenchement sur iOS**　Le système planifie l’exécution en arrière-plan. Pour une heure précise, ajoutez l’action d’automatisation DSHarness dans **Raccourcis → Automatisation personnelle**.

**Ouvrir l’établi**　Touchez `+` près de la zone de saisie puis **Ouvrir l'établi**. Accédez aux actions dans **Rapide**, changez d’onglet sandbox dans **Terminal** et inspectez les appels d’outils dans **Chronologie**. Vous pouvez aussi mettre un message en file pendant le streaming d’une réponse.

<p align="center">
  <a href="assets/readme/en/ios-actions.webp"><img src="assets/readme/en/ios-actions.webp" width="23%" alt="Menu d’outils et pièces jointes"></a>
  <a href="assets/readme/en/bench.webp"><img src="assets/readme/en/bench.webp" width="23%" alt="Actions rapides de l’Atelier"></a>
  <a href="assets/readme/en/terminal.webp"><img src="assets/readme/en/terminal.webp" width="23%" alt="Terminal sandbox sur iPhone"></a>
  <a href="assets/readme/en/schedule.webp"><img src="assets/readme/en/schedule.webp" width="23%" alt="Éditeur de nouvelle automatisation"></a>
</p>

<details>
<summary><b>Discussion temporaire et historique</b></summary>

Utilisez la **Discussion temporaire** pour tester un prompt sans rien conserver après la sortie. Rejouez vos échanges existants depuis l’Atelier ou importez un fichier `conversations.json` exporté depuis DeepSeek.

<p align="center">
  <a href="assets/readme/en/temporary.webp"><img src="assets/readme/en/temporary.webp" width="31%" alt="Discussion temporaire sur iPhone"></a>
</p>

</details>

### Modèles locaux, multimodal et capacités mobiles

<p align="center">
  <a href="assets/readme/en/local.webp"><img src="assets/readme/en/local.webp" width="31%" alt="Import GGUF, miroirs de téléchargement et stockage dans Modèles locaux"></a>
  <a href="assets/readme/en/media.webp"><img src="assets/readme/en/media.webp" width="31%" alt="Réglages multimodaux image, musique et vidéo"></a>
  <a href="assets/readme/en/skills.webp"><img src="assets/readme/en/skills.webp" width="31%" alt="Raccourcis Siri, niveaux d’autorisation et compétences IA locales"></a>
</p>

Importez des fichiers GGUF ou gérez les téléchargements dans **Modèles locaux** en vérifiant la mémoire requise. Configurez séparément les fournisseurs image, musique et vidéo dans **Multimodal**. Gérez Raccourcis Siri, autorisations système et fichiers `SKILL.md` dans **Capacités mobiles et compétences IA**, ou passez un espace en lecture seule.

<a id="glass"></a>

## Liquid Glass, plugins et partage

<p align="center">
  <a href="assets/readme/en/looks.webp"><img src="assets/readme/en/looks.webp" width="100%" alt="Carte de partage Liquid Glass, options de Thème et Liquid Glass et Galerie de plugins"></a>
</p>

Choisissez une couleur, l’intensité du flou et l’icône d’application dans **Thème et Liquid Glass**, ou ajoutez des matériaux de verre, animations de réflexion et compagnons depuis la [Galerie de plugins](https://github.com/mionio233-collab/dsh-go-plugins). Dans l’Atelier, touchez **Créer une carte à partager**, choisissez le nombre de tours et l’affichage des questions ou statistiques avant d’enregistrer ou partager l’image.

<details>
<summary><b>Voir thèmes, icônes, plugins et carte de partage sur iPhone</b></summary>

<p align="center">
  <a href="assets/readme/en/theme.webp"><img src="assets/readme/en/theme.webp" width="23%" alt="Apparence, couleurs d’accent et icônes officielles"></a>
  <a href="assets/readme/en/appearance.webp"><img src="assets/readme/en/appearance.webp" width="23%" alt="Plugins de thème, intensité du flou et Slim Mode"></a>
  <a href="assets/readme/en/plugins.webp"><img src="assets/readme/en/plugins.webp" width="23%" alt="Galerie de plugins"></a>
  <a href="assets/readme/en/share.webp"><img src="assets/readme/en/share.webp" width="23%" alt="Aperçu de Partager l’instantané"></a>
</p>

</details>

## Nouveautés récentes · 25–30 décembre

| Domaine | Évolutions |
| --- | --- |
| Atelier iOS natif | SwiftUI avec Liquid Glass iOS 26, quatre modes de tâche et niveaux d’approbation, jusqu’à 16 tours d’outils, terminal sandbox, Calendrier, Rappels, navigation, partage et Raccourcis. Corrections pour les retours d’outils et budgets de réflexion Anthropic. |
| Conversations | Brouillons, pièces jointes, formules, modes et espaces indépendants par fil. Les tâches d’arrière-plan laissent la saisie libre. Sauvegarde incrémentielle par session pour éviter pertes et réapparitions. |
| Documents et médias | Création et lecture natives de fichiers Word, PowerPoint et Excel. Compatibilité Office et gestion Photos améliorées. Génération d’images, musique et vidéo ; aperçu intégré HTML, SVG, PDF, ZIP, code et médias, relecture de chats et cartes de partage en verre. |
| Apparence | Cinq thèmes, trois niveaux de flou, quatre icônes, vague de points entre Discussion et Tâche, en-tête flouté progressif et fond aurore sombre. Défilement 120 Hz optimisé dans la galerie de plugins, cache d’images et streaming amélioré. |
| Comptes et langues | Sept langues d’interface intégrées (简体中文, 繁體中文, English, 日本語, 한국어, Español et Français), invites de localisation plus claires, vérification du nom d’utilisateur avant inscription, réutilisation de vérification et suppression du compte dans l’app. |
| Automatisation et fichiers | Tâches planifiées, application stricte de la lecture seule, séparation des pièces jointes homonymes et validation avant écriture lors des imports ou remplacements de modèles. |

Les versions App Store et TestFlight se mettent à jour via leurs canaux respectifs. Les builds GitHub conservent la vérification de mise à jour intégrée.

## Installation et code source

- **Installer** via l’[App Store](https://apps.apple.com/app/id6852107321) (achat unique hors Chine continentale au tarif local) ou [rejoindre TestFlight](https://testflight.apple.com/join/v1gJrgH4).
- **Compiler** depuis le [code source iOS v1.3.2](iosApp) avec le [guide Xcode](iosApp/README.md). Les fichiers IPA non signés sur [GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases) doivent être signés par vos soins.

<sub>Toutes les captures d’écran de cette page ont été réalisées sur un iPhone réel en français ; certaines présentent des zones ciblées et masquent les domaines privés. Les fonctionnalités peuvent varier selon la version et le canal de distribution.</sub>

[Journal des modifications](CHANGELOG.md) · [Signaler un problème](https://github.com/mionio233-collab/dsharness-go/issues) · [Confidentialité](https://dsharnessgo.top/privacy.html) · [Conditions d’utilisation](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [Licences tierces](THIRD_PARTY_LICENSES)

DSHarness Go est un client mobile tiers indépendant, sans affiliation, mandat, partenariat ni approbation de DeepSeek. DeepSeek conserve ses noms, marques, logos et droits d’auteur. Les composants tiers et ressources communautaires restent soumis à leurs licences respectives.
