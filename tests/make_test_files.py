"""Generate real-world test documents for the file readers.

Usage: python3 make_test_files.py <out_dir>
Writes the documents plus expected.json: {file: {"phrases": [...], "password": "...", "expect": "text|password|scanned"}}
Needs: reportlab, fpdf2, python-docx, python-pptx, openpyxl, qpdf and soffice (LibreOffice) on PATH.
"""
import json
import os
import shutil
import subprocess
import sys

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
exp = {}


def p(name):
    return os.path.join(out, name)


# 1. reportlab, standard Type1 font (WinAnsi), two pages
from reportlab.lib.pagesizes import A4
from reportlab.pdfgen import canvas

c = canvas.Canvas(p("simple.pdf"), pagesize=A4)
c.setFont("Helvetica", 12)
c.drawString(72, 800, "Quarterly report for LocalMind")
c.drawString(72, 780, "Revenue grew 42 percent. Café costs fell – “nicely”.")
c.showPage()
c.setFont("Helvetica-Bold", 14)
c.drawString(72, 800, "Second page heading")
c.drawString(72, 780, "Total: 1,234.56 INR")
c.save()
exp["simple.pdf"] = {"phrases": ["Quarterly report for LocalMind", "Revenue grew 42 percent", "Café", "Second page heading", "1,234.56 INR", "[Page 2]"]}

# 2. fpdf2 with an embedded Unicode TrueType font (Type0 + ToUnicode)
from fpdf import FPDF

font = None
for cand in ["/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
             "/usr/share/fonts/truetype/google-fonts/ofl/opensans/OpenSans[wdth,wght].ttf"]:
    if os.path.exists(cand):
        font = cand
        break
if font is None:
    for root, _, files in os.walk("/usr/share/fonts"):
        for f in files:
            if f.endswith(".ttf") and "Italic" not in f:
                font = os.path.join(root, f)
                break
        if font:
            break
pdf = FPDF()
pdf.add_page()
pdf.add_font("U", "", font)
pdf.set_font("U", size=12)
pdf.multi_cell(0, 8, "Unicode font test: naïve résumé, Ελληνικά, ₹ 500, “smart quotes” and an em—dash.", new_x="LMARGIN", new_y="NEXT")
pdf.multi_cell(0, 8, "Line two of the unicode document.", new_x="LMARGIN", new_y="NEXT")
pdf.output(p("unicode_fpdf.pdf"))
exp["unicode_fpdf.pdf"] = {"phrases": ["Unicode font test", "naïve résumé", "₹ 500", "Line two of the unicode document"]}

# 3. Word document (python-docx) with a table
import docx

d = docx.Document()
d.add_heading("Incident Summary", level=1)
d.add_paragraph("The VAPT finding was closed after the workaround was verified.")
t = d.add_table(rows=2, cols=2)
t.cell(0, 0).text = "Severity"
t.cell(0, 1).text = "High"
t.cell(1, 0).text = "Status"
t.cell(1, 1).text = "Closed"
d.add_paragraph("Final line with ampersand & angle <brackets>.")
d.save(p("report.docx"))
exp["report.docx"] = {"phrases": ["Incident Summary", "VAPT finding was closed", "Severity", "High", "Closed", "ampersand & angle <brackets>"]}

# 4. LibreOffice-made PDF from the docx (CID fonts, ToUnicode, often compressed xref)
subprocess.run(["soffice", "--headless", "--convert-to", "pdf", "--outdir", out, p("report.docx")],
               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=180)
shutil.move(p("report.pdf"), p("libreoffice.pdf"))
exp["libreoffice.pdf"] = {"phrases": ["Incident Summary", "VAPT finding was closed", "Severity", "ampersand & angle"]}

# 5. ODT via LibreOffice
subprocess.run(["soffice", "--headless", "--convert-to", "odt", "--outdir", out, p("report.docx")],
               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=180)
exp["report.odt"] = {"phrases": ["Incident Summary", "VAPT finding was closed", "Severity"]}

# 6. PowerPoint with notes
from pptx import Presentation

pr = Presentation()
s = pr.slides.add_slide(pr.slide_layouts[1])
s.shapes.title.text = "Roadmap 2027"
s.placeholders[1].text = "Ship vision models\nAdd file uploads"
s.notes_slide.notes_text_frame.text = "Speaker note about timelines"
s2 = pr.slides.add_slide(pr.slide_layouts[1])
s2.shapes.title.text = "Second slide title"
s2.placeholders[1].text = "Benchmarks look good"
pr.save(p("deck.pptx"))
exp["deck.pptx"] = {"phrases": ["[Slide 1]", "Roadmap 2027", "Ship vision models", "Speaker note about timelines", "[Slide 2]", "Benchmarks look good"]}

# 7. Excel workbook with shared strings, numbers, two sheets
import openpyxl

wb = openpyxl.Workbook()
ws = wb.active
ws.title = "Budget"
ws.append(["Item", "Cost"])
ws.append(["Phone", 25999])
ws.append(["Case", 499.5])
ws2 = wb.create_sheet("Notes")
ws2["A1"] = "Remember to compare prices"
wb.save(p("budget.xlsx"))
exp["budget.xlsx"] = {"phrases": ["[Sheet: Budget]", "Item | Cost", "Phone | 25999", "499.5", "[Sheet: Notes]", "Remember to compare prices"]}

# 8. qpdf variants: object streams, and every standard encryption revision
def qpdf(args, src, dst):
    subprocess.run(["qpdf"] + args + [p(src), p(dst)], check=True)


qpdf(["--object-streams=generate", "--compress-streams=y"], "libreoffice.pdf", "objstm.pdf")
exp["objstm.pdf"] = exp["libreoffice.pdf"]
qpdf(["--allow-weak-crypto", "--encrypt", "", "owner1", "40", "--"], "simple.pdf", "enc_rc4_40_nopw.pdf")
exp["enc_rc4_40_nopw.pdf"] = exp["simple.pdf"]
qpdf(["--allow-weak-crypto", "--encrypt", "", "owner1", "128", "--use-aes=n", "--"], "simple.pdf", "enc_rc4_128_nopw.pdf")
exp["enc_rc4_128_nopw.pdf"] = exp["simple.pdf"]
qpdf(["--encrypt", "", "owner1", "128", "--use-aes=y", "--"], "unicode_fpdf.pdf", "enc_aes128_nopw.pdf")
exp["enc_aes128_nopw.pdf"] = exp["unicode_fpdf.pdf"]
qpdf(["--encrypt", "", "owner1", "256", "--"], "libreoffice.pdf", "enc_aes256_nopw.pdf")
exp["enc_aes256_nopw.pdf"] = exp["libreoffice.pdf"]
qpdf(["--encrypt", "21031990", "owner1", "256", "--"], "simple.pdf", "enc_aes256_pw.pdf")
exp["enc_aes256_pw.pdf"] = dict(exp["simple.pdf"], password="21031990")
exp["enc_aes256_pw.pdf#nopw"] = {"file": "enc_aes256_pw.pdf", "expect": "password"}
qpdf(["--encrypt", "secret", "owner1", "128", "--use-aes=y", "--"], "simple.pdf", "enc_aes128_pw.pdf")
exp["enc_aes128_pw.pdf"] = dict(exp["simple.pdf"], password="secret")

# 9. scanned-style PDF: only an image, no text layer
from reportlab.lib.utils import ImageReader
import io
from PIL import Image

img = Image.new("RGB", (400, 200), (255, 255, 255))
buf = io.BytesIO()
img.save(buf, format="PNG")
buf.seek(0)
c = canvas.Canvas(p("scanned.pdf"), pagesize=A4)
c.drawImage(ImageReader(buf), 72, 600, 400, 200)
c.showPage()
c.save()
exp["scanned.pdf"] = {"expect": "scanned"}

# 10. plain text-ish files
with open(p("notes.md"), "w", encoding="utf-8") as f:
    f.write("# Notes\n\n- buy milk\n- ship LocalMind 2.0 ✅\n")
exp["notes.md"] = {"phrases": ["# Notes", "ship LocalMind 2.0 ✅"]}
with open(p("legacy.txt"), "wb") as f:
    f.write("Caf\xe9 in Windows-1252".encode("latin-1"))
exp["legacy.txt"] = {"phrases": ["Café in Windows-1252"]}
with open(p("page.html"), "w", encoding="utf-8") as f:
    f.write("<html><head><style>body{}</style><script>var x=1;</script></head><body><h1>Title &amp; more</h1><p>Para one</p><ul><li>Item A</li></ul></body></html>")
exp["page.html"] = {"phrases": ["Title & more", "Para one", "• Item A"], "absent": ["var x", "body{}"]}

with open(p("expected.json"), "w", encoding="utf-8") as f:
    json.dump(exp, f, ensure_ascii=False, indent=1)
print("wrote", len(exp), "cases to", out)
