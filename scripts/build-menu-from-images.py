from pathlib import Path

from PIL import Image
from reportlab.pdfgen import canvas


ROOT = Path(__file__).resolve().parents[1]
SOURCES = [
    ROOT / "server" / "config" / "menu-pages" / "01-precios-sin-triangular.png",
    ROOT / "server" / "config" / "menu-pages" / "02-sabores.jpg",
    ROOT / "server" / "config" / "menu-pages" / "03-sabores.jpg",
]
OUTPUT = ROOT / "output" / "pdf" / "menu-kevins-pizza.pdf"
SERVER_COPY = ROOT / "server" / "config" / "menu-kevins-pizza.pdf"


def build(output: Path) -> None:
    output.parent.mkdir(parents=True, exist_ok=True)
    first_size = Image.open(SOURCES[0]).size
    document = canvas.Canvas(str(output), pagesize=first_size, pageCompression=1)
    for source in SOURCES:
        with Image.open(source) as image:
            width, height = image.size
        document.setPageSize((width, height))
        document.drawImage(str(source), 0, 0, width=width, height=height)
        document.showPage()
    document.save()


if __name__ == "__main__":
    build(OUTPUT)
    SERVER_COPY.write_bytes(OUTPUT.read_bytes())
    print(OUTPUT)
