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
| Géométrie | RoomPlan (LiDAR requis) | ARCore : visée des coins (`capture.rs`) |
| Sans capteur adapté | DA3Metric-Large, à mesurer sur l'appareil | idem |
| Meubles et sanitaires | idem Android | EfficientDet-Lite2 (COCO) via LiteRT |
| Radiateurs, compteurs, prises | petit détecteur à entraîner | idem |
| Matériaux, questions libres | Gemma 4 E2B via LiteRT-LM | idem |
| Affichage 3D | RealityKit | OpenGL ES 3 |
| Cœur | Rust via UniFFI | Rust via UniFFI |

L'interface et la capture restent natives : RoomPlan est une API Swift et ARCore s'intègre en
Kotlin ou en C. Tout ce qui est partagé est en Rust.

## Capture sans LiDAR

La profondeur estimée par la caméra est peu fiable sur un mur blanc uni. L'utilisateur vise donc :

1. le sol, une fois ;
2. chaque coin au sol ;
3. la jonction entre un mur et le plafond ;
4. deux coins opposés de chaque porte ou fenêtre.

Seule la position du téléphone est utilisée. Le cœur redresse les angles presque droits (moins de
6 degrés) et laisse les vrais murs en biais. Les coins sont les faces intérieures : la surface ne
dépend pas de l'épaisseur des murs, qui n'est pas mesurable et vaut 10 cm par défaut.

Ensuite, équipements et réseaux se placent aussi par visée, contre le mur, le sol ou le plafond.

- **Visée stabilisée** : la marque utilise la moyenne des positions juste avant l'appui.
- **Cloisons communes** : quand deux pièces se font face à moins de 60 cm, l'écart entre leurs faces
  donne l'épaisseur réelle, chaque pièce garde sa moitié, et les ouvertures traversent les deux.
- **Reprise** : le repère d'ARCore change à chaque lancement. Viser les deux bouts d'un mur connu
  suffit à retrouver sa position (`Placement::align`).

Limites : les coins doivent être visibles et le suivi ARCore dérive sur les longs parcours.

## Rendu 3D (Android)

Les shaders sont dans `android/app/src/main/assets/shaders` et tournent aussi dans un navigateur (WebGL 2).

1. Carte d'ombre vue du soleil.
2. Scène lissée (4x), matières calculées (parquet, brique, carrelage...), coupe remplie au stencil.
3. Occlusion ambiante à demi-taille, adoucie.
4. Verre dépoli : Android ne sait pas flouter ce qui est derrière une surface caméra ou 3D. Compose
   transmet donc la position des panneaux, et la surface dessine elle-même le flou et la réfraction.

Une image n'est calculée que si quelque chose bouge.

## Précision de la capture

- Une ancre ARCore est posée au début de chaque pièce : quand ARCore corrige sa carte, les mesures suivent.
- L'aimant ramène un coin sur l'intersection des plans verticaux détectés, à moins de 15 cm.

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
