import json
from pathlib import Path

from reportlab.lib.colors import HexColor
from reportlab.lib.enums import TA_CENTER
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import mm
from reportlab.pdfgen.canvas import Canvas
from reportlab.platypus import Paragraph, Table, TableStyle


ROOT = Path(__file__).resolve().parents[1]
CATALOG = ROOT / "server" / "config" / "catalog.json"
OUTPUT = ROOT / "output" / "pdf" / "menu-kevins-pizza.pdf"


def cop(cents: int) -> str:
    return "$" + f"{cents // 100:,}".replace(",", ".")


def main() -> None:
    products = json.loads(CATALOG.read_text(encoding="utf-8"))
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    width, height = A4
    canvas = Canvas(str(OUTPUT), pagesize=A4)

    red = HexColor("#A51D1D")
    cream = HexColor("#FFF8F0")
    charcoal = HexColor("#202020")
    gold = HexColor("#E0A928")

    canvas.setFillColor(cream)
    canvas.rect(0, 0, width, height, fill=1, stroke=0)
    canvas.setFillColor(red)
    canvas.roundRect(18 * mm, height - 69 * mm, width - 36 * mm, 49 * mm, 8 * mm, fill=1, stroke=0)

    canvas.setFillColor(HexColor("#FFFFFF"))
    canvas.setFont("Helvetica-Bold", 28)
    canvas.drawCentredString(width / 2, height - 38 * mm, "KEVIN'S PIZZA")
    canvas.setFont("Helvetica", 12)
    canvas.drawCentredString(width / 2, height - 49 * mm, "Sabor que reúne - pedidos para recoger y a domicilio")

    styles = getSampleStyleSheet()
    title_style = ParagraphStyle(
        "section", parent=styles["Heading2"], alignment=TA_CENTER,
        fontName="Helvetica-Bold", fontSize=17, leading=21, textColor=red,
    )
    canvas.setFillColor(red)
    canvas.setFont("Helvetica-Bold", 17)
    canvas.drawCentredString(width / 2, height - 88 * mm, "NUESTRO MENÚ")
    canvas.setFillColor(gold)
    canvas.roundRect(width / 2 - 17 * mm, height - 92 * mm, 34 * mm, 1.5 * mm, 0.7 * mm, fill=1, stroke=0)

    rows = []
    for item in products:
        rows.append([
            Paragraph(f"<b>{item['name']}</b>", ParagraphStyle("item", parent=styles["BodyText"], fontSize=13, leading=17, textColor=charcoal)),
            Paragraph(f"<b>{cop(item['priceCents'])}</b>", ParagraphStyle("price", parent=styles["BodyText"], fontSize=13, leading=17, textColor=red, alignment=TA_CENTER)),
        ])

    table = Table(rows, colWidths=[121 * mm, 35 * mm], rowHeights=20 * mm)
    table.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (-1, -1), HexColor("#FFFFFF")),
        ("BOX", (0, 0), (-1, -1), 1, HexColor("#E7D9CC")),
        ("INNERGRID", (0, 0), (-1, -1), 0.6, HexColor("#E7D9CC")),
        ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
        ("LEFTPADDING", (0, 0), (0, -1), 7 * mm),
        ("ROUNDEDCORNERS", [5 * mm]),
    ]))
    table.wrapOn(canvas, width, height)
    table.drawOn(canvas, 27 * mm, height - 185 * mm)

    canvas.setFillColor(charcoal)
    canvas.setFont("Helvetica-Bold", 13)
    canvas.drawCentredString(width / 2, 72 * mm, "¿CÓMO HACER TU PEDIDO?")
    canvas.setFont("Helvetica", 11)
    canvas.drawCentredString(width / 2, 62 * mm, "Escribe como hablarías con una persona")
    canvas.drawCentredString(width / 2, 54 * mm, "Ejemplo: Quiero dos pizzas personales y una gaseosa, por favor")

    canvas.setFillColor(red)
    canvas.roundRect(37 * mm, 24 * mm, width - 74 * mm, 17 * mm, 5 * mm, fill=1, stroke=0)
    canvas.setFillColor(HexColor("#FFFFFF"))
    canvas.setFont("Helvetica-Bold", 11)
    canvas.drawCentredString(width / 2, 30.5 * mm, "Escribe HOLA o MENÚ cuando quieras comenzar")
    canvas.save()
    print(OUTPUT)


if __name__ == "__main__":
    main()
