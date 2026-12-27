# Feuille de route

1. **Cœur (fait)** : modèle, validation, annulation, export GLB, API mobile.
2. **App iOS avec LiDAR** : RoomPlan vers `add_scanned_walls`, vue 3D, édition au doigt.
   Critère : une pièce scannée, écart inférieur à 2 % face au télémètre laser.
3. **Plusieurs pièces et étages** : alignement des scans, escaliers, trémies.
4. **IA locale** : Gemma 4 E2B pour les matériaux, puis détecteur dédié aux équipements.
   Critère : précision et rappel publiés par classe, sur des logements jamais vus à l'entraînement.
5. **Réseaux** : tracé en réalité augmentée, photos des travaux avant fermeture des murs.
6. **Android** : ajustement de plans en Rust sur ARCore Raw Depth.
7. **Exports** : IFC, USDZ, DXF, plan PDF.

## Limites connues du cœur

- Pas encore de murs courbes, de plafonds en pente ni de portes orientées.
- L'escalier est droit.
- Les jonctions de murs se superposent aux angles au lieu d'être découpées.
- Le détecteur d'équipements demande un jeu de photos annotées à constituer.
