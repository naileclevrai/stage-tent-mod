import re
import zipfile

jar = r"C:\Users\riche\Desktop\Theatrical\StageTents\run\mods\ImmersiveVehicles-dev.jar"
z = zipfile.ZipFile(jar)
# Find classes that mention _item.png or textures/items
needles = [b"_item.png", b"textures/items/", b"models/item/"]
for name in z.namelist():
    if not name.endswith(".class"):
        continue
    data = z.read(name)
    if any(n in data for n in needles):
        print(name)
