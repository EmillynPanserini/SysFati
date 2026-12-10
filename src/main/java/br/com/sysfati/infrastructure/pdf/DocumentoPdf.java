package br.com.sysfati.infrastructure.pdf;

import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import org.librepdf.openpdf.fonts.Liberation;
import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.ColumnText;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfPageEventHelper;
import org.openpdf.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;

final class DocumentoPdf {

    private static final Color AZUL = new Color(0x18181B);
    private static final Color CREME = new Color(0xFAFAFA);
    private static final Color DOURADO = new Color(0x0D9488);
    private static final Color GRAFITE = new Color(0x18181B);
    private static final Color CINZA = new Color(0x697386);
    private static final Color BORDA = new Color(0xDCE0E6);

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("dd/MM/uuuu", PT_BR);
    private static final DateTimeFormatter INSTANTE = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm XXX", PT_BR);
    private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");
    private static final float MARGEM = 36;

    record Cabecalho(String titulo, String empresa, String cnpj, short ano, String recorte) {}

    private final Document documento;
    private final Font texto;
    private final Font destaque;
    private final Font cabecalho;
    private final Font nota;
    private final Font titulo;

    private DocumentoPdf(Document documento) throws IOException {
        this.documento = documento;
        var regular = Liberation.SANS.create().getBaseFont();
        var negrito = Liberation.SANS_BOLD.create().getBaseFont();
        texto = new Font(regular, 9, Font.NORMAL, GRAFITE);
        destaque = new Font(negrito, 9, Font.NORMAL, AZUL);
        cabecalho = new Font(negrito, 9, Font.NORMAL, Color.WHITE);
        nota = new Font(regular, 8, Font.NORMAL, CINZA);
        titulo = new Font(negrito, 20, Font.NORMAL, AZUL);
    }

    static byte[] gerar(Cabecalho dados, boolean paisagem, Consumer<DocumentoPdf> conteudo) {
        var saida = new ByteArrayOutputStream();
        var pagina = paisagem ? PageSize.A4.rotate() : PageSize.A4;
        var documento = new Document(pagina, MARGEM, MARGEM, 46, 48);
        try {
            var pdf = new DocumentoPdf(documento);
            var writer = PdfWriter.getInstance(documento, saida);
            writer.setPageEvent(pdf.rodape(dados.titulo()));
            documento.addTitle(dados.titulo());
            documento.addAuthor("SysFati");
            documento.addSubject("SysFati — Sistema Contábil");
            documento.addCreator("SysFati");
            documento.open();
            try {
                pdf.apresentar(dados);
                conteudo.accept(pdf);
            } finally {
                documento.close();
            }
        } catch (IOException erro) {
            throw new UncheckedIOException("Falha ao compor o documento contábil.", erro);
        }
        return saida.toByteArray();
    }

    private void apresentar(Cabecalho dados) throws IOException {
        paragrafo("SysFati", titulo, 6);
        paragrafo(dados.titulo(), titulo, 5);
        paragrafo(dados.empresa(), destaque, 2);
        if (dados.cnpj() != null) {
            paragrafo("CNPJ " + dados.cnpj(), texto, 2);
        }
        paragrafo("Exercício " + dados.ano() + " • " + dados.recorte(), texto, 2);
        paragrafo("Emitido em " + instante(OffsetDateTime.now(BRASILIA)), nota, 14);
    }

    private PdfPageEventHelper rodape(String nome) {
        return new PdfPageEventHelper() {
            @Override
            public void onEndPage(PdfWriter writer, Document pagina) {
                var canvas = writer.getDirectContent();
                canvas.saveState();
                canvas.setColorStroke(DOURADO);
                canvas.moveTo(pagina.left(), 36);
                canvas.lineTo(pagina.right(), 36);
                canvas.stroke();
                canvas.restoreState();
                ColumnText.showTextAligned(canvas, Element.ALIGN_LEFT, frase("SysFati  •  " + nome, nota),
                        pagina.left(), 24, 0);
                ColumnText.showTextAligned(canvas, Element.ALIGN_RIGHT, frase("Página " + writer.getPageNumber(), nota),
                        pagina.right(), 24, 0);
            }
        };
    }

    void secao(String valor) {
        paragrafo(valor, destaque, 4);
    }

    void texto(String valor) {
        paragrafo(valor, texto, 5);
    }

    void nota(String valor) {
        paragrafo(valor, nota, 7);
    }

    private void paragrafo(String valor, Font fonte, float espaco) {
        var p = new Paragraph(frase(valor, fonte));
        p.setLeading(fonte.getSize() * 1.35f);
        p.setSpacingAfter(espaco);
        documento.add(p);
    }

    PdfPTable tabela(float[] larguras, String contexto, String... colunas) {
        var tabela = new PdfPTable(larguras);
        tabela.setWidthPercentage(100);
        tabela.setSplitRows(true);
        tabela.setSplitLate(false);
        tabela.setSpacingAfter(9);
        if (contexto != null) {
            var celula = celula(contexto, destaque, Element.ALIGN_LEFT, CREME);
            celula.setColspan(colunas.length);
            tabela.addCell(celula);
        }
        for (String coluna : colunas) {
            tabela.addCell(celula(coluna, cabecalho, Element.ALIGN_LEFT, AZUL));
        }
        tabela.setHeaderRows(contexto == null ? 1 : 2);
        return tabela;
    }

    void linha(PdfPTable tabela, boolean realce, int primeiraNumerica, String... valores) {
        for (int i = 0; i < valores.length; i++) {
            tabela.addCell(celula(valores[i], realce ? destaque : texto,
                    i >= primeiraNumerica ? Element.ALIGN_RIGHT : Element.ALIGN_LEFT,
                    realce ? CREME : Color.WHITE));
        }
    }

    void adicionar(PdfPTable tabela) {
        documento.add(tabela);
    }

    private static PdfPCell celula(String valor, Font fonte, int alinhamento, Color fundo) {
        var celula = new PdfPCell(frase(valor, fonte));
        celula.setPadding(5);
        celula.setUseDescender(true);
        celula.setVerticalAlignment(Element.ALIGN_TOP);
        celula.setHorizontalAlignment(alinhamento);
        celula.setBackgroundColor(fundo);
        celula.setBorder(Rectangle.BOTTOM);
        celula.setBorderColor(BORDA);
        return celula;
    }

    private static Phrase frase(String valor, Font fonte) {
        String texto = Normalizer.normalize(valor == null ? "" : valor, Normalizer.Form.NFC)
                .replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ");
        var base = fonte.getBaseFont();
        if (texto.codePoints().anyMatch(cp -> cp != '\n' && !base.charExists(cp))) {
            throw new RegraViolada("O relatório contém caracteres sem representação na fonte PDF.");
        }
        return new Phrase(texto, fonte);
    }

    static String dinheiro(BigDecimal valor) {
        if (valor == null) {
            return "—";
        }
        var formato = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(PT_BR));
        formato.setMaximumFractionDigits(Math.max(2, valor.scale()));
        formato.setRoundingMode(RoundingMode.UNNECESSARY);
        return formato.format(valor);
    }

    static String data(LocalDate valor) {
        return DATA.format(valor);
    }

    static String intervalo(LocalDate inicio, LocalDate fim) {
        return data(inicio) + " a " + data(fim);
    }

    static String instante(OffsetDateTime valor) {
        return INSTANTE.format(valor);
    }
}
