## Correctif des pendrillons en 1.1.1-perf.3

Le journal de Nailec-Stage-Modpack confirme le chargement de perf.2. La sauvegarde RAVE 2026 contient une rangée de 131 ancrages de pendrillon au même niveau, entre Z=47 et Z=177. Ce type utilisait encore la grille animée de l’ancien renderer.

Le pendrillon rejoint maintenant le chemin statique. Sa rangée partage la recherche d’ancrages et utilise 12 quads, rail compris, indépendamment de sa largeur. Le test couvre le parcours de la rangée de 131 ancrages et vérifie le budget géométrique jusqu’à 512 blocs. Le gain en jeu reste à mesurer.

# StageTents — rideaux statiques 1.1.1-perf.2

Une rangée continue de rideaux partage maintenant la même liste d’ancrages dans les chunks chargés. L’ancienne limite de 48 blocs vers la gauche et 64 vers la droite donnait plusieurs débuts à une rangée de 131 blocs. Chaque début pouvait déclencher un dessin supplémentaire de tissu déjà couvert.

Le rideau fermé émet 12 quads pour toute la rangée, rail inclus. Le rideau entrouvert émet jusqu’à 18 quads et le rideau noué 26. Le coût en géométrie reste constant avec la largeur. Les modes changent instantanément et le tissu est plat, sans vent ni plis animés. Les paramètres enregistrés, la teinture et les collisions restent gérés par les blocs existants.

Le rendu passe toujours par un dessin mis en cache par rangée. L’ancrage peut se trouver dans une section de chunk différente du tissu suspendu. Le test hors jeu couvre les 131 ancrages dans les quatre directions, une coupure de rangée et les budgets géométriques jusqu’à 512 blocs. Les FPS restent à mesurer dans le Zénith.

Les résultats ci-dessous concernent le candidat précédent, 1.1.1-perf.1.

# StageTents — candidat performances 1.1.1-perf.1

Travaux réalisés le 11 novembre 2026 à partir du diagnostic frigos/rideaux. Le JAR est un candidat de test : les contrôles locaux ci-dessous ne sont pas une mesure des FPS du modpack.

## Changements livrés

### Frigos

- Variantes à 8, 6 et 4 segments, même seed, placement, couleurs et dimensions générales. La géométrie proche à 8 segments est identique aux sources avant optimisation. Les seuils provisoires utilisent une hystérésis à 16–18 et 29–32 blocs ; le contenu conserve sa coupure existante à 48 blocs. Façade, vitre, bandeau et interactions restent séparés.
- Sur les pipelines supportés, un VBO persistant est partagé par `(seed, segments)`. La boucle Java de soumission des produits ne tourne plus à chaque image : elle intervient au premier upload d'une variante. La pose, la normale et la lumière passent par des uniformes ; un changement d'éclairage ne réuploade pas le contenu. Le shader conserve le modèle d'éclairage, l'overlay et le brouillard vanilla, ainsi que les LED full-bright.
- Shimmer et les shaderpacks utilisent le chemin VertexConsumer compatible. La détection prend en charge les API Iris/Oculus actuelles et anciennes ; en cas d'API inconnue ou défaillante avec un mod de shaders présent, le repli reste actif. `-Dstagetents.fridgeGpu=false` force le chemin compatible pour comparer les backends.
- Cache limité à 64 variantes et 48 Mio de tableaux CPU + réservation des VBO potentiels (36 octets par sommet). Cette réservation évite de dépasser le budget au premier upload. Le test vérifie que 64 seeds proches tiennent simultanément, pour ne pas créer un cycle permanent d'évictions/reconstructions. Les objets JVM, les buffers temporaires partagés et le buffer d'indices global Minecraft ne sont pas compris dans cette réservation. Sans GPU, la réservation ne représente pas de VRAM réellement allouée.
- Les buffers évincés sont fermés sur le thread de rendu ; le cache est purgé au rechargement des ressources et à la sortie du monde. Un réassort sélectionne une nouvelle seed. Les clés de cache des frigos immobiles sont réutilisées entre les images.

### Soumission compatible, machines, tuyaux et câbles

- `MeshKit.draw` transforme puis transmet chaque sommet par un appel complet au VertexConsumer. La transformation garde l'ordre arithmétique JOML ; les buffers empaquetés sont identiques à l'ancienne boucle, y compris les 256 niveaux de couleur, les matériaux lumineux et les normales sous rotation/échelle. Cela concerne aussi les machines et le repli CPU des frigos.
- Les tuyaux de bière/gaz et les câbles électriques qui passent par `DraftHoseRenderer.tube` gardent leur géométrie en cache. Le cache ne stocke ni UV d'atlas ni lumière : ces données restent appliquées au dessin. Les tracés sont immuables dans les clés ; déplacer un point ou changer rayon/couleur sélectionne une autre géométrie. Limites : 256 entrées et 8 Mio de tableaux + estimation des points de clé, purge sur rechargement/sortie du monde.
- Le ciblage et l'affichage des prises électriques consultent les block entities des chunks déjà chargés, dans les mêmes bornes et le même ordre de départage que le balayage précédent. Ils ne parcourent plus tous les blocs d'air du voisinage et ne demandent aucun chargement de chunk. Les tests d'occlusion et de portée restent appliqués.
- Les caches de meshes des machines et les états d'animation de la scène mobile sont également purgés au rechargement et à la sortie du monde.

### Rideaux

- Rejet de la ligne entière avant construction, relighting et transformation des sommets, à partir de son AABB conservatrice déjà agrandie. Le test utilise les matrices du passage de rendu en cours et des coordonnées relatives pour conserver la précision loin de l'origine. `shouldRenderOffScreen=true` est conservé : un pied hors écran peut donc toujours dessiner une nappe visible. Le mouvement d'ouverture/nouage est actualisé avant le rejet, sans reconstruire la géométrie invisible.
- Sélection des rangées avant la déformation ; toutes les colonnes, l'ourlet final, les deux sens de vue et l'éclairage sont conservés. Le relighting reste espacé de dix ticks.
- Grilles temporaires de construction réutilisées dans un cache de travail de huit dimensions, limité à 4 Mio de tableaux primitifs. Chaque nappe possède ensuite sa propre copie ; aucune géométrie ne partage des tableaux modifiables avec une autre ligne. Les calculs de largeur, cintrage et amplitude sont faits par rangée ; les plis et plusieurs sinus/cosinus sont faits par colonne.
- Le cache des meshes reste limité à 32 Mio de tableaux primitifs avec expiration et LRU. Les états de mouvement, grilles temporaires et tableaux de dessin sont purgés aux changements de monde et de ressources. La géométrie est encore reconstruite pendant les transitions visibles : le réemploi de topologie complète ou une déformation entièrement en shader restent des pistes distinctes.

## Mesures et contrôles locaux

Commande complète :

```powershell
.\gradlew.bat checkRenderPerformance checkRenderSubmission checkDrapeConstruction checkFridgeShader build --offline
```

Ces outils utilisent Java 17 comme Minecraft 1.20.1. `checkFridgeShader` crée un contexte OpenGL masqué puis le détruit ; il nécessite un GPU disponible et ne lance pas Minecraft.

| Contrôle | Résultat local |
|---|---|
| 64 seeds frigos, géométrie proche | Empreinte identique aux sources HEAD avant modification |
| Quads sur ces 64 seeds | 170 249 / 133 688 / 97 127 : proche / intermédiaire / lointain (−21,5 % / −42,9 %) |
| Cache frigos | 64 variantes proches conservées sans éviction, budget respecté après renouvellement, compteurs remis à zéro à la purge |
| Rideau synthétique, trois LOD | Attributs émis identiques à la version initiale, y compris vent, normales et lumière |
| Sommets de grille évalués dans ce test | 234 / 130 / 78 au lieu de 234 dans les trois cas |
| Construction de rideaux animés | 48 combinaisons de largeur/ouverture/nouage identiques aux sources avant modification, y compris raccords et solides |
| Quatre tracés de tuyaux | Buffers identiques : horizontal, vertical, points confondus, tracé épinglé avec un point répété |
| Immutabilité et budget des tuyaux | Déplacement de point invalide la sélection ; retour à l'ancien tracé retrouve le mesh ; budget et purge vérifiés |
| Soumission CPU de 2 650 quads | Dernière passe : médiane de 7 séries alternées de 300 dessins, 243,1 ms avant / 85,8 ms après, soit environ 65 % de temps CPU en moins dans ce microbenchmark |
| Réemploi de tuyaux | 300 constructions : 36,2 ms et 31,5 Mo alloués ; 300 accès chauds au cache : 0,66 ms et 8 Ko alloués (test isolé de construction/accès, hors dessin et génération des listes d'appel) |
| Shader frigos | Compilation/édition de liens OpenGL 3.2 sur RTX 3060 ; comparaison avec le shader vanilla sur huit vues, deux éclairages et les deux formes de brouillard : aucun écart sur 32 768 composantes RGBA, avec textures de test |

Les microbenchmarks mesurent les chemins isolés et fluctuent avec le JIT, la machine et la charge. Le facteur CPU de soumission ne se transpose pas en facteur de FPS. La comparaison GPU vérifie les images isolées des produits ; elle ne teste pas l'ordre complet des passes avec la vitre et les autres mods dans un monde.

## Diagnostics en jeu

Ajouter `-Dstagetents.renderDiagnostics=true` aux arguments JVM du client. Les compteurs sont désactivés par défaut et agrégés environ toutes les dix secondes dans le journal, sans log par image.

- `fridgeCandidates` : appels au renderer ; `fridgeDrawn` : rejet arrière passé, bandeau compris ; `fridgeNear/Mid/Far` : contenus sélectionnés. `fridgeQuads` inclut le bandeau et les quads GPU ; multiplier par quatre pour les sommets géométriques.
- `fridgeGpuUploads`, `fridgeGpuDraws`, `fridgeCpuVertices` distinguent les uploads exceptionnels, les dessins persistants et la soumission CPU répétée. Hits/misses/évictions concernent les variantes du cache.
- `fridgeCacheReservedBytes` : réservation CPU + VBO potentiels ; `fridgeGpuBytes` : octets des VBO effectivement créés, hors indices partagés.
- `drapeRuns` : lignes dédupliquées avant culling ; `drapeCulledRuns` : lignes rejetées avant construction/dessin ; `drapeEvaluatedVertices` : sommets de tissu effectivement transformés ; `drapeSubmittedVertices` : sommets émis, solides compris. Reconstructions et relights sont séparés.
- `drapeCachePayloadBytes`, `drapeWorkspaceBytes`, `tubeCacheBytes` : tableaux de meshes, espaces de travail et cache des tuyaux. Les en-têtes et collections JVM ne sont pas des octets de tableaux et ne sont pas une mesure de RAM totale.
- `*BuildNs`, `*DrawNs`, `*TotalNs` : durées CPU cumulées et inclusives ; ne pas les additionner. Le résidu du total moins construction/dessin contient la sélection et le reste du renderer. Désactiver les diagnostics pour les mesures finales de frame time.

## Validation en monde restant nécessaire

Aucun enregistrement JFR ou FPS avant/après du modpack n'a été réalisé. La compilation utilise Forge 47.2.1, dépendance du dépôt ; l'instance du diagnostic utilise 47.4.20. La correspondance binaire du JAR original du rapport avec HEAD n'a pas été établie. Les références des tests proviennent des sources avant modification.

Avant diffusion stable, reprendre les huit étapes du rapport : même monde, caméra, réglages, versions et RackWorks, JIT/chargements terminés ; plusieurs passes de 40–60 s en alternant avant/après ; frame times médian/p95/p99, CPU, allocations et mémoire ; frigos seuls puis rideaux seuls puis scène complète ; contenu proche/loin et face/dos ; rideaux longs, multichunks, vent, raccords et transitions ; éclairage jour/nuit ; F3+T, changement de pack, sortie/rechargement et déchargement de chunks ; alt-tab, serveur dédié et multijoueur ; configuration Embeddium/ImmediatelyFast/Shimmer et chemin sans ces optimisations. Vérifier aussi le ciblage des prises aux limites de chunks après placement/retrait.

Le VBO persistant est volontairement désactivé avec Shimmer : ce mod profite de la soumission CPU optimisée et des autres changements, sans promesse de prise en charge d'un shader personnalisé dans ses passes de bloom. Les seuils visuels LOD et l'ordre de rendu avec la vitre doivent être validés à plusieurs résolutions dans l'instance cible.
