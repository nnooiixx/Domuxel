# Architecture

## Principe

L'IA ne dessine pas la 3D. Les capteurs mesurent, l'IA nomme, l'utilisateur confirme, et Rust
construit un modèle paramétrique dont la 3D est déduite.

```
Capteurs (LiDAR, caméra) ──> murs, ouvertures, dimensions ─┐
Modèle de vision local ────> étiquettes + confiance ───────┼─> Command ─> validation ─> Building ─> maillage ─> GLB
Utilisateur ───────────────> corrections ──────────────────┘
```

Un maillage brut n'est pas éditable : on ne peut pas lui demander « passe le plafond à 2,70 m ».
Un modèle paramétrique le permet, pèse quelques Ko, et se vérifie.

## Choix techniques

| Besoin | iOS | Android |
| --- | --- | --- |
| Interface | SwiftUI | Jetpack Compose |
| Géométrie | RoomPlan (LiDAR requis) | ARCore Raw Depth + ajustement de plans |
| Sans capteur adapté | DA3Metric-Large, à mesurer sur l'appareil | idem |
| Objets (radiateur, compteur, prise...) | petit détecteur entraîné pour Domuxel | idem |
| Matériaux, questions libres | Gemma 4 E2B via LiteRT-LM | idem |
| Affichage 3D | RealityKit ou Filament | Filament |
| Cœur | Rust via UniFFI | Rust via UniFFI |

L'interface et la capture restent natives : RoomPlan est une API Swift et ARCore s'intègre en
Kotlin ou en C. Tout ce qui est partagé est en Rust.

## Licences des modèles

- Gemma 4 : Apache 2.0.
- Depth Anything 3 : Small, Base, Metric-Large et Mono-Large sont en Apache 2.0. Large et Giant
  sont en CC BY-NC, donc exclus d'un produit commercial.
- Revérifier la licence du fichier exact avant chaque livraison.

## Tuyaux et câbles cachés

Une caméra ne voit pas dans un mur. Chaque élément porte une `Evidence` :

- `measured` : capteur ;
- `detected` : vu sur une image ;
- `inferred` : déduit, affiché en transparence ;
- `manual` : confirmé par l'utilisateur.

Une provenance absente vaut `inferred` avec une confiance de 0. L'application ne doit jamais
présenter un tracé `inferred` comme sûr avant un perçage.

## Conventions

- Mètres, `z` vers le haut. L'export glTF convertit en `y` vers le haut.
- Un mur est défini par son axe et son épaisseur. Une surface de pièce suit le contour fourni.
- Une commande passe entièrement ou pas du tout.
- Le JSON est sauvegardé, le maillage est toujours recalculé.
