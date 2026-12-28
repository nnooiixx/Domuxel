# Feuille de route

1. **Cœur (fait)** : modèle, validation, annulation, export GLB, API mobile.
2. **App Android (écrite, à valider sur Galaxy S25)** : capture par visée, vue 3D, partage GLB.
   Critère : écart inférieur à 2 % face à un mètre sur une vraie pièce.
3. **Confort (écrit)** : maisons enregistrées, reprise, cloisons communes, édition au doigt, plan PDF.
4. **Équipements et réseaux (écrit)** : placement et tracé par visée.
5. **IA locale (commencée)** : meubles et sanitaires reconnus par EfficientDet. Ensuite Gemma 4 E2B pour les matériaux, puis détecteur dédié aux équipements.
   Critère : précision et rappel par classe, sur des logements jamais vus à l'entraînement.
6. **App iOS** : RoomPlan vers `add_scanned_walls`.
7. **Exports** : IFC, USDZ, DXF.

## Limites connues du cœur

- Pas encore de murs courbes, de plafonds en pente ni de portes orientées.
- L'escalier est droit.
- Les jonctions de murs se superposent aux angles au lieu d'être découpées.
- Le détecteur d'équipements demande un jeu de photos annotées à constituer.
