import re
import sys
import zipfile

jar, name = sys.argv[1], sys.argv[2]
data = zipfile.ZipFile(jar).read(name)
for s in re.findall(rb"[\x20-\x7e]{3,}", data):
    print(s.decode())
