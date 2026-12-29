package com.acttub.actingapi.integration.document;

import java.awt.image.BufferedImage;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.lang.reflect.Field;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.spec.SecretKeySpec;
import javax.imageio.ImageIO;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import com.acttub.actingapi.integration.process.ChildProcess;
import kr.dogfoot.hwplib.object.HWPFile;
import kr.dogfoot.hwplib.object.bodytext.Section;
import kr.dogfoot.hwplib.object.bodytext.control.Control;
import kr.dogfoot.hwplib.object.bodytext.control.ControlTable;
import kr.dogfoot.hwplib.object.bodytext.control.table.Cell;
import kr.dogfoot.hwplib.object.bodytext.control.table.Row;
import kr.dogfoot.hwplib.object.bodytext.paragraph.Paragraph;
import kr.dogfoot.hwplib.object.bodytext.paragraph.text.HWPChar;
import kr.dogfoot.hwplib.object.docinfo.DocInfo;
import kr.dogfoot.hwplib.object.fileheader.FileHeader;
import kr.dogfoot.hwplib.object.fileheader.FileVersion;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.DirectoryEntry;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.DocumentEntry;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.DocumentInputStream;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.Entry;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.NPOIFSFileSystem;
import kr.dogfoot.hwplib.reader.ForFileHeader;
import kr.dogfoot.hwplib.reader.bodytext.ForSection;
import kr.dogfoot.hwplib.reader.docinfo.ForDocInfo;
import kr.dogfoot.hwplib.util.binary.Obfuscation;
import kr.dogfoot.hwplib.util.compoundFile.reader.CompoundFileReader;
import kr.dogfoot.hwplib.util.compoundFile.reader.StreamReader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.filter.DecodeResult;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.filter.FlateFilterDecoderStream;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDTransparencyGroup;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * 문서 파일(txt·docx·hwpx·pdf·hwp)에서 글자만 뽑는다. 대본 원본(reading.script)이 쓴다.
 *
 * <p>형식은 확장자가 아니라 파일 머리로 가른다. 대본에서는 탭이 뜻을 갖는다(배역과 대사를 탭으로 가르는 대본이 많다) —
 * 탭을 공백으로 뭉개지 않고, 표는 칸을 탭으로, 행을 줄로 잇는다. 칸이 하나뿐인 표(글상자)는 문단을 그대로 줄로 둔다.
 *
 * <p>PDF 는 그려진 위치로 줄을 다시 세우지 않고 내용 순서대로 읽는다. 공개 희곡과 한글(Hancom PDF) 문서로 잰 결과
 * 위치 정렬은 2단 편집에서 두 단을 한 줄로 섞고, 내용 순서가 더 맞았다(SOMA-593 C2 비교).
 *
 * <p>글자가 하나도 없는 PDF(스캔·사진)는 쪽마다 그림으로 그려 서버 안의 tesseract 로 글자를 인식한다 — 그림과 글을 바깥 서비스로
 * 보내지 않고, 운영 서버 CPU 하나로 11쪽이 약 20초라 같은 45초 상한 안에 든다(SOMA-651).
 */
public final class DocumentText {
    private static final byte[] OLE2 = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
    private static final byte[] ZIP = {'P', 'K', 3, 4};
    private static final byte[] HWP3 = "HWP Document File".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PDF = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    /**
     * zip 안 XML 하나를 이만큼 넘게 풀면 읽지 않는다 — 작은 파일이 끝없이 풀리는 압축 폭탄을 막는다. 10,000줄 대본의 줄마다 글꼴·간격을 따로
     * 적고 넷으로 토막 낸 워드 문서가 15MB 다.
     */
    private static final long XML_MAX_BYTES = 25L * 1024 * 1024;
    /** XML 하나에 나오는 서로 다른 이름(요소·속성·이름공간)의 상한. XML 을 읽는 쪽이 이름을 모두 힙에 쥔다. 표본 워드 문서는 43개다. */
    private static final int XML_MAX_NAMES = 2_000;
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");
    private static final String COMPATIBILITY = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    /**
     * hwp 에서 hwplib 이 읽는 흐름(문서 정보와 본문)을 모두 풀었을 때의 상한. hwplib 은 상한을 받지 않고 푼 크기보다 훨씬 많은 힙을 쓴다.
     * 글자 한도를 채운 대본이 1MB 안팎이다.
     */
    private static final long HWP_MAX_BYTES = 10L * 1024 * 1024;
    /**
     * PDF 에서 그림이 아닌 스트림을 풀 때의 상한. 한 쪽의 내용(양식·무늬 포함), 한 쪽의 글꼴, 문서의 객체 묶음에 각각 쓴다. PDFBox 는
     * 상한을 받지 않는다. 메모리는 자식의 힙 상한({@link DocumentProcess})이 막고, 이 상한은 하나뿐인 읽기 자리를 45초까지 쥐지 않고
     * 바로 거절하려고 둔다. hwp 의 {@link #HWP_MAX_BYTES} 도 같다.
     */
    private static final long PDF_MAX_BYTES = 10L * 1024 * 1024;
    private static final Pattern HWPX_SECTION = Pattern.compile("Contents/section(\\d+)\\.xml");
    /** 글자 인식은 쪽마다 2초 가까이 걸린다(CPU 하나). 이보다 길면 45초 상한 안에 끝나지 않을 수 있어 읽지 않는다. */
    private static final int OCR_MAX_PAGES = 15;
    /** 쪽을 그릴 해상도(72dpi 의 3배). 운영과 같은 배포판에서 이 값으로 11쪽 그림 PDF 를 띄어쓰기까지 읽었다. */
    private static final float OCR_DPI = 216;
    /**
     * 그림 하나로 힙에 올릴 픽셀 수의 상한. 쪽을 그린 그림과 쪽 안에 든 그림(원래 크기) 하나하나에 같이 쓴다. A3 한 쪽을
     * {@link #OCR_DPI} 로 그리면 약 890만, 600dpi 로 스캔한 A4 는 약 3,500만이다.
     */
    private static final long OCR_MAX_PIXELS = 40_000_000;
    /** 쪽 하나의 인식 상한. 끊는 건 부르는 쪽의 45초 상한이고, 이 값은 부르는 쪽이 없을 때 프로세스가 남지 않게 한다. */
    private static final Duration OCR_PAGE_TIMEOUT = Duration.ofSeconds(45);

    private DocumentText() {
    }

    /** 뽑은 결과. 글자가 하나도 없으면(빈 문서, 인식한 글자도 없는 그림 PDF) 읽지 못한 것이다. */
    public sealed interface Extracted {
    }

    public record Text(String value) implements Extracted {
    }

    /** 유니코드 글자 수가 한도를 넘었다. 넘는 순간 멈추므로 나머지는 읽지 않았다. */
    public record TooLong() implements Extracted {
    }

    /** @param cause 로그용 사유 — 화면에는 한 문구만 보인다 */
    public record Unreadable(String cause) implements Extracted {
    }

    /** 서버가 켜질 때 부른다. 실행 jar 안의 라이브러리를 요청 중에 풀지 않고, 풀지 못하면 뜨지 않게 한다. */
    public static void prepare() {
        DocumentProcess.prepare();
    }

    /** 글 파일은 여기서 읽고, 해석기가 필요한 형식은 메모리 상한이 있는 자식({@link DocumentProcess})이 읽는다. */
    public static Extracted read(Path file, int maxCodePoints) {
        try {
            return switch (sniff(file)) {
                case PDF, HWP, ZIP -> parse(DocumentProcess.run(DocumentText.class, file, maxCodePoints));
                case HWP3, TEXT -> read(file, maxCodePoints, null);
            };
        } catch (DocumentProcess.Failed failed) {
            return new Unreadable(failed.getMessage());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /**
     * 인자가 셋(파일, 글자 한도, 결과를 적을 파일)이면 자식으로서 읽는다. 하나(파일)면 서버처럼 자식을 띄워 읽고 결과를 찍는다 — 구운 이미지에서
     * 이 길이 도는지 {@code deploy/home/smoke.sh} 가 본다.
     */
    public static void main(String[] args) throws IOException {
        if (args.length == 1) {
            System.out.println(format(read(Path.of(args[0]), 1_000)));
            return;
        }
        Extracted extracted = read(Path.of(args[0]), Integer.parseInt(args[1]), ChildProcess.find("tesseract"));
        Files.write(Path.of(args[2]), format(extracted).getBytes(StandardCharsets.UTF_8));
    }

    /** 자식이 서버에 넘기는 모양. 첫 줄이 종류이고 그다음이 글이나 까닭이다. */
    private static String format(Extracted extracted) {
        return switch (extracted) {
            case Text text -> "text\n" + text.value();
            case TooLong tooLong -> "too_long\n";
            case Unreadable unreadable -> "unreadable\n" + unreadable.cause();
        };
    }

    private static Extracted parse(String result) {
        int line = result.indexOf('\n');
        String value = result.substring(line + 1);
        return switch (result.substring(0, line)) {
            case "text" -> new Text(value);
            case "too_long" -> new TooLong();
            default -> new Unreadable(value);
        };
    }

    /**
     * 이 자바 안에서 읽는다. 서버는 부르지 않는다.
     *
     * @param tesseract 글자 인식 프로그램의 경로. null 이면 서버에 없다.
     */
    static Extracted read(Path file, int maxCodePoints, String tesseract) {
        try {
            String text = switch (sniff(file)) {
                case PDF -> pdf(file, maxCodePoints, tesseract);
                case HWP -> hwp(file, maxCodePoints);
                case HWP3 -> throw new Refused("hwp3");
                case ZIP -> zip(file, maxCodePoints);
                case TEXT -> plain(file, maxCodePoints);
            };
            String cleaned = CONTROL.matcher(text.replace("\r\n", "\n").replace('\r', '\n')).replaceAll("");
            if (cleaned.isBlank()) return new Unreadable("no_text");
            return cleaned.codePointCount(0, cleaned.length()) > maxCodePoints ? new TooLong() : new Text(cleaned);
        } catch (Limit limit) {
            return new TooLong();
        } catch (Refused refused) {
            return new Unreadable(refused.getMessage());
        } catch (Exception | StackOverflowError broken) {
            return new Unreadable("broken: " + broken.getClass().getSimpleName());
        }
    }

    private enum Kind { PDF, HWP, HWP3, ZIP, TEXT }

    private static Kind sniff(Path file) throws IOException {
        byte[] head = new byte[1024];
        int length;
        try (InputStream in = Files.newInputStream(file)) {
            length = in.readNBytes(head, 0, head.length);
        }
        head = Arrays.copyOf(head, length);
        if (startsWith(head, OLE2)) return Kind.HWP;
        if (startsWith(head, HWP3)) return Kind.HWP3;
        if (startsWith(head, ZIP)) return Kind.ZIP;
        if (indexOf(head, PDF) >= 0) return Kind.PDF;
        return Kind.TEXT;
    }

    // ---- txt ----

    private static String plain(Path file, int max) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(8192);
        }
        if (startsWith(head, new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF})) return decode(file, 3, StandardCharsets.UTF_8, max);
        if (startsWith(head, new byte[] {(byte) 0xFF, (byte) 0xFE})) return decode(file, 2, StandardCharsets.UTF_16LE, max);
        if (startsWith(head, new byte[] {(byte) 0xFE, (byte) 0xFF})) return decode(file, 2, StandardCharsets.UTF_16BE, max);
        for (byte b : head) {
            if (b == 0) throw new Refused("binary");
        }
        try {
            return decode(file, 0, StandardCharsets.UTF_8, max);
        } catch (CharacterCodingException notUtf8) {
            try {
                // 한국어 윈도의 메모장이 오래 써 온 인코딩. EUC-KR 을 품는다.
                return decode(file, 0, Charset.forName("x-windows-949"), max);
            } catch (CharacterCodingException notKorean) {
                throw new Refused("unknown_encoding");
            }
        }
    }

    /** 엄격하게 푼다 — 틀린 바이트를 대체 글자로 바꾸지 않아야 다른 인코딩을 시도할 수 있다. */
    private static String decode(Path file, int skip, Charset charset, int max) throws IOException {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        StringBuilder out = new StringBuilder();
        try (InputStream in = Files.newInputStream(file); Reader reader = new InputStreamReader(in, decoder)) {
            in.skipNBytes(skip);
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) > 0) {
                out.append(buffer, 0, read);
                if (out.length() > 2L * max + 2) throw new Limit();
            }
        }
        return out.toString();
    }

    // ---- docx · hwpx ----

    /** zip 안 XML 의 요소 이름. 둘 다 문단 → 런 → 글 구조이고 표는 행 → 칸이다. */
    private record Markup(String namespace, String paragraph, String run, String text, String tab, Set<String> breaks,
            String row, String cell) {
    }

    private static final Markup WORD = new Markup("http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "p", "r", "t", "tab", Set.of("br", "cr"), "tr", "tc");
    private static final Markup HANGUL = new Markup("http://www.hancom.co.kr/hwpml/2011/paragraph",
            "p", "run", "t", "tab", Set.of("lineBreak"), "tr", "tc");

    private static String zip(Path file, int max) throws IOException, XMLStreamException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            ZipEntry word = zip.getEntry("word/document.xml");
            if (word != null) {
                Lines lines = new Lines(max);
                xml(zip, word, WORD, lines);
                return lines.text();
            }
            List<ZipEntry> sections = new ArrayList<>();
            zip.stream().filter(entry -> HWPX_SECTION.matcher(entry.getName()).matches()).forEach(sections::add);
            if (sections.isEmpty()) throw new Refused("unknown_zip");
            sections.sort((a, b) -> Integer.compare(sectionNumber(a), sectionNumber(b)));
            Lines lines = new Lines(max);
            for (ZipEntry section : sections) {
                xml(zip, section, HANGUL, lines);
            }
            return lines.text();
        }
    }

    private static int sectionNumber(ZipEntry entry) {
        Matcher matcher = HWPX_SECTION.matcher(entry.getName());
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : Integer.MAX_VALUE;
    }

    private static void xml(ZipFile zip, ZipEntry entry, Markup markup, Lines lines) throws IOException, XMLStreamException {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (InputStream in = new Bounded(zip.getInputStream(entry), XML_MAX_BYTES)) {
            XMLStreamReader reader = factory.createXMLStreamReader(in);
            int runs = 0;
            int texts = 0;
            int fallbacks = 0;
            Set<String> names = new HashSet<>();
            while (reader.hasNext()) {
                int event = reader.next();
                countNames(reader, event, names);
                if ((event == XMLStreamConstants.START_ELEMENT || event == XMLStreamConstants.END_ELEMENT)
                        && COMPATIBILITY.equals(reader.getNamespaceURI()) && "Fallback".equals(reader.getLocalName())) {
                    // 글상자는 같은 글을 새 모양(Choice)과 옛 모양(Fallback)으로 두 번 담는다. Choice 만 읽는다.
                    fallbacks += event == XMLStreamConstants.START_ELEMENT ? 1 : -1;
                    continue;
                }
                if (fallbacks > 0) continue;
                if (event == XMLStreamConstants.START_ELEMENT || event == XMLStreamConstants.END_ELEMENT) {
                    if (!markup.namespace().equals(reader.getNamespaceURI())) continue;
                    String name = reader.getLocalName();
                    boolean start = event == XMLStreamConstants.START_ELEMENT;
                    if (name.equals(markup.run())) runs += start ? 1 : -1;
                    else if (name.equals(markup.text())) texts += start ? 1 : -1;
                    else if (name.equals(markup.paragraph()) && !start) lines.paragraphEnd();
                    else if (name.equals(markup.row())) {
                        if (start) lines.rowStart(); else lines.rowEnd();
                    } else if (name.equals(markup.cell()) && start) lines.cellStart();
                    // 문단 속성의 탭 위치 정의(w:tabs/w:tab)는 글이 아니다 — 런 안의 탭만 글이다.
                    else if (start && runs > 0 && name.equals(markup.tab())) lines.append("\t");
                    else if (start && runs > 0 && markup.breaks().contains(name)) lines.append("\n");
                } else if ((event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) && texts > 0) {
                    lines.append(reader.getText());
                }
            }
            reader.close();
        }
    }

    private static void countNames(XMLStreamReader reader, int event, Set<String> names) {
        if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
            names.add(reader.getPITarget());
        } else if (event == XMLStreamConstants.START_ELEMENT) {
            names.add(reader.getLocalName());
            for (int i = 0; i < reader.getAttributeCount(); i++) {
                names.add(reader.getAttributeLocalName(i));
            }
            for (int i = 0; i < reader.getNamespaceCount(); i++) {
                names.add(reader.getNamespacePrefix(i));
                names.add(reader.getNamespaceURI(i));
            }
        }
        if (names.size() > XML_MAX_NAMES) throw new Refused("xml_too_large");
    }

    // ---- pdf ----

    private static String pdf(Path file, int max, String tesseract) throws IOException {
        PdfLimits.CURRENT.set(new PdfLimits());
        try {
            return pdfText(file, max, tesseract);
        } finally {
            PdfLimits.CURRENT.remove();
        }
    }

    private static String pdfText(Path file, int max, String tesseract) throws IOException {
        PDDocument document;
        try {
            // 내용 캐시를 힙이 아니라 임시 파일에 둔다 — 50MB PDF 도 힙을 크게 쓰지 않는다.
            document = Loader.loadPDF(file.toFile(), "", null, null, IOUtils.createTempFileOnlyStreamCache());
        } catch (InvalidPasswordException locked) {
            throw new Refused("encrypted");
        }
        try (document) {
            PDFTextStripper stripper = new LineOrderStripper(max);
            stripper.setLineSeparator("\n");
            StringBuilder out = new StringBuilder();
            stripper.writeText(document, new Writer() {
                @Override
                public void write(char[] chars, int offset, int length) {
                    out.append(chars, offset, length);
                    if (out.length() > 2L * max + 2) throw new Limit();
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            });
            // 글자 쪽과 그림 쪽이 섞인 PDF 는 글자 쪽만 읽는다. 그림 쪽 인식까지 하면 시간이 쪽 수만큼 늘어난다.
            return out.toString().isBlank() ? ocr(document, max, tesseract) : out.toString();
        }
    }

    private static String ocr(PDDocument document, int max, String tesseract) throws IOException {
        int pages = document.getNumberOfPages();
        if (pages > OCR_MAX_PAGES) throw new Refused("scanned_too_many_pages");
        for (PDPage page : document.getPages()) checkPageSize(page.getCropBox());
        if (tesseract == null) throw new Refused("no_ocr");
        // PDFBox 는 문서의 그림과 풀어 놓은 그림을 SoftReference 로 쥐어, 그린 쪽들이 힙이 찰 때까지 남는다.
        // 쪽마다 한 번만 그리므로 쥘 까닭이 없다.
        document.setResourceCache(null);
        PDFRenderer renderer = new BoundedRenderer(document);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pages; i++) {
            out.append(recognize(tesseract, renderer.renderImageWithDPI(i, OCR_DPI, ImageType.GRAY))).append('\n');
            if (out.length() > 2L * max + 2) throw new Limit();
        }
        return out.toString();
    }

    /** 그릴 쪽의 크기. {@code PDFRenderer} 와 같은 식으로 센다. 쪽을 돌려도 가로와 세로가 바뀔 뿐 픽셀 수는 같다. */
    private static void checkPageSize(PDRectangle box) {
        checkPixels(pixels(box.getWidth()), pixels(box.getHeight()));
    }

    private static long pixels(float points) {
        return (long) (points * (OCR_DPI / 72));
    }

    private static void checkPixels(long width, long height) {
        // 한 변이 1픽셀이 안 되면 PDFBox 가 1로 올린다. 파일이 적은 크기라 곱이 넘칠 수 있어 나눠 견준다.
        if (Math.max(height, 1) > OCR_MAX_PIXELS / Math.max(width, 1)) throw new Refused("page_too_large");
    }

    /** 출력은 파이프가 아니라 임시 파일로 받는다 — 파이프를 끝까지 읽는 동안은 시간 상한을 볼 수 없다. */
    private static String recognize(String tesseract, BufferedImage page) throws IOException {
        Path image = Files.createTempFile("ocr-", ".png");
        Path text = Files.createTempFile("ocr-", ".txt");
        Process process = null;
        try {
            ImageIO.write(page, "png", image.toFile());
            process = ChildProcess.start(List.of(tesseract, image.toString(), "stdout", "-l", "kor+eng", "--psm", "6"),
                    ProcessBuilder.Redirect.to(text.toFile()));
            if (!process.waitFor(OCR_PAGE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) throw new IOException("tesseract timed out");
            if (process.exitValue() != 0) throw new IOException("tesseract exit " + process.exitValue());
            return Files.readString(text);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Refused("interrupted");
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            Files.deleteIfExists(image);
            Files.deleteIfExists(text);
        }
    }

    /**
     * 그린 순서(내용 순서)대로 읽되, 같은 높이로 연달아 그린 글자 묶음 안에서 앞 글자 폭의 절반 넘게 왼쪽으로 되돌아간 글자가
     * 있으면 그 묶음만 가로 위치 순으로 세운다. 운영의 macOS PDF(2026-10-08)가 한 줄의 한글을 먼저, 괄호·부호를 나중에 그려
     * 「없네( ) , ?」로 읽혔다. 쪽 전체를 위치로 세우면 2단 편집의 두 단이 한 줄로 섞이고(표본 대본집 1,111줄), 문턱이 없으면
     * 앞 글자와 살짝 겹쳐 그린 따옴표가 앞으로 넘어간다(「않고‘ 크루즈’」).
     */
    private static final class LineOrderStripper extends PDFTextStripper {
        private static final float SAME_LINE = 0.5f;
        private final long maxGlyphs;
        private long glyphs;

        LineOrderStripper(int max) {
            maxGlyphs = 2L * max + 2;
        }

        /** 한 쪽의 글자는 쪽이 끝나야 쓰이고 그때까지 모두 힙에 있다. 쓰는 자리의 한도와 같은 수에서 먼저 멈춘다. */
        @Override
        protected void processTextPosition(TextPosition text) {
            if (++glyphs > maxGlyphs) throw new Limit();
            super.processTextPosition(text);
        }

        @Override
        public void processPage(PDPage page) throws IOException {
            PdfLimits.startPage(page);
            super.processPage(page);
        }

        @Override
        public void showForm(PDFormXObject form) throws IOException {
            PdfLimits.countPlain(form.getCOSObject());
            super.showForm(form);
        }

        @Override
        protected void writePage() throws IOException {
            for (List<TextPosition> article : getCharactersByArticle()) {
                int start = 0;
                for (int i = 1; i <= article.size(); i++) {
                    if (i == article.size() || Math.abs(article.get(i).getYDirAdj() - article.get(start).getYDirAdj()) > SAME_LINE) {
                        List<TextPosition> run = article.subList(start, i);
                        if (stepsBack(run)) {
                            run.sort(Comparator.comparingDouble(TextPosition::getXDirAdj));
                        }
                        start = i;
                    }
                }
            }
            super.writePage();
        }

        private static boolean stepsBack(List<TextPosition> run) {
            for (int i = 1; i < run.size(); i++) {
                TextPosition previous = run.get(i - 1);
                if (run.get(i).getXDirAdj() < previous.getXDirAdj() - Math.max(previous.getWidthDirAdj() / 2, 1f)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final class BoundedRenderer extends PDFRenderer {
        BoundedRenderer(PDDocument document) {
            super(document);
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
            return new PageDrawer(parameters) {
                @Override
                public void processPage(PDPage page) throws IOException {
                    PdfLimits.startPage(page);
                    super.processPage(page);
                }

                @Override
                public void showForm(PDFormXObject form) throws IOException {
                    PdfLimits.countPlain(form.getCOSObject());
                    super.showForm(form);
                }

                @Override
                protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
                    super.processOperator(operator, OperatorName.SET_TEXT_RENDERINGMODE.equals(operator.getName()) ? unclipped(operands) : operands);
                }

                /** 그림은 쪽에 작게 놓여도 원래 크기로 풀린다. 풀기 전에 그림과 그 가림막의 크기를 본다. */
                @Override
                public void drawImage(PDImage image) throws IOException {
                    checkImageSize(image);
                    PdfLimits.decodingImage(true);
                    try {
                        super.drawImage(image);
                    } finally {
                        PdfLimits.decodingImage(false);
                    }
                }

                @Override
                protected void processTransparencyGroup(PDTransparencyGroup group) throws IOException {
                    PdfLimits.countPlain(group.getCOSObject());
                    super.processTransparencyGroup(group);
                }
            };
        }
    }

    /**
     * 글자 모양으로 자르는 그리기 방식(4~7)을 자르지 않는 같은 방식(0~3)으로 바꾼다. PDFBox 는 자를 글자의 윤곽을 묶음이 끝날 때까지 모두 힙에
     * 쌓는다. 글자는 똑같이 그려지고, 그 뒤에 그리는 그림이 글자 모양으로 잘리지 않을 뿐이다.
     */
    private static List<COSBase> unclipped(List<COSBase> operands) {
        return operands.size() == 1 && operands.getFirst() instanceof COSNumber mode && mode.intValue() >= 4 && mode.intValue() <= 7
                ? List.of(COSInteger.get(mode.intValue() - 4)) : operands;
    }

    private static void checkImageSize(PDImage image) throws IOException {
        checkPixels(image.getWidth(), image.getHeight());
        if (!(image instanceof PDImageXObject object)) return;
        for (PDImageXObject mask : Arrays.asList(object.getSoftMask(), object.getMask())) {
            if (mask != null) checkPixels(mask.getWidth(), mask.getHeight());
        }
    }

    // ---- hwp (5.0) ----

    private static String hwp(Path file, int max) throws Exception {
        checkHwpSize(file);
        Lines lines = new Lines(max);
        for (Section section : hwpSections(file)) {
            hwpParagraphs(Arrays.asList(section.getParagraphs()), lines);
        }
        return lines.text();
    }

    /**
     * {@code HWPReader} 는 쓰지 않는다 — 마지막 문단 뒤에 메모가 아닌 레코드가 남은 파일이면 그 메모 읽기가 끝나지 않고, 끊어도
     * 멈추지 않는다(1.1.11).
     */
    private static List<Section> hwpSections(Path file) throws Exception {
        CompoundFileReader container = new CompoundFileReader(file.toFile());
        HWPFile hwp = new HWPFile();
        FileHeader header = hwp.getFileHeader();
        ForFileHeader.read(header, container.getChildStreamReader("FileHeader", false, null));
        if (header.hasPassword()) throw new Refused("encrypted");
        boolean compressed = header.isCompressed();
        FileVersion version = header.getVersion();
        DocInfo info = hwp.getDocInfo();
        new ForDocInfo().read(info, container.getChildStreamReader("DocInfo", compressed, version));
        // 배포용 문서는 본문이 암호화된 ViewText 에 있다.
        boolean distribution = header.isDistribution();
        container.moveChildStorage(distribution ? "ViewText" : "BodyText");
        for (int i = 0; i < info.getDocumentProperties().getSectionCount(); i++) {
            String name = "Section" + i;
            StreamReader section = distribution
                    ? container.getChildStreamReaderForDistribution(name, compressed, version)
                    : container.getChildStreamReader(name, compressed, version);
            section.setDocInfo(info);
            ForSection.read(hwp.getBodyText().addNewSection(), section);
        }
        return hwp.getBodyText().getSectionList();
    }

    /**
     * hwplib 에 넘기기 전에, hwplib 이 읽을 흐름을 상한 있는 스트림으로 끝까지 풀어 본다(힙에 담지 않고 센다). 압축 여부는
     * FileHeader 의 속성 첫 비트이고, 풀리지 않는 흐름은 그 크기 그대로 센다.
     */
    private static void checkHwpSize(Path file) throws Exception {
        try (NPOIFSFileSystem fs = new NPOIFSFileSystem(file.toFile(), true)) {
            byte[] header;
            try (InputStream in = fs.getRoot().createDocumentInputStream("FileHeader")) {
                header = in.readNBytes(40);
            }
            boolean compressed = header.length >= 37 && (header[36] & 1) != 0;
            long total = 0;
            for (Entry entry : fs.getRoot()) {
                String name = entry.getName();
                if (entry instanceof DocumentEntry info && name.equals("DocInfo")) {
                    total += hwpStreamSize(info, compressed, false);
                } else if (entry instanceof DirectoryEntry sections && (name.equals("BodyText") || name.equals("ViewText"))) {
                    for (Entry section : sections) {
                        if (section instanceof DocumentEntry body) total += hwpStreamSize(body, compressed, name.equals("ViewText"));
                    }
                }
                if (total > HWP_MAX_BYTES) throw new Refused("too_large");
            }
        }
    }

    private static long hwpStreamSize(DocumentEntry document, boolean compressed, boolean encrypted) throws Exception {
        if (!compressed) return document.getSize();
        byte[] buffer = new byte[64 * 1024];
        long size = 0;
        try (InputStream raw = new DocumentInputStream(document);
                InputStream in = new InflaterInputStream(encrypted ? decrypt(raw) : raw, new Inflater(true))) {
            int read;
            while ((read = in.read(buffer)) > 0) {
                size += read;
                if (size > HWP_MAX_BYTES) throw new Refused("too_large");
            }
        } catch (ZipException | EOFException notDeflated) {
            return document.getSize();
        }
        return size;
    }

    /** 배포용 본문(ViewText)은 레코드 머리 4바이트와 열쇠를 숨긴 256바이트 뒤가 AES 암호문이다. hwplib 의 {@code StreamReader} 와 같다. */
    private static InputStream decrypt(InputStream in) throws IOException, GeneralSecurityException {
        in.skipNBytes(4);
        byte[] keyed = in.readNBytes(256);
        if (keyed.length < 256) throw new EOFException();
        Obfuscation.transform(keyed);
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyed, 4 + (keyed[0] & 15), 16, "AES"));
        return new CipherInputStream(in, cipher);
    }

    private static void hwpParagraphs(Iterable<Paragraph> paragraphs, Lines lines) throws Exception {
        for (Paragraph paragraph : paragraphs) {
            List<Control> controls = paragraph.getControlList();
            int control = 0;
            if (paragraph.getText() != null) {
                StringBuilder normal = new StringBuilder();
                for (HWPChar ch : paragraph.getText().getCharList()) {
                    switch (ch.getType()) {
                        case Normal -> normal.append((char) ch.getCode());
                        case ControlChar -> {
                            if (ch.getCode() == 10) normal.append('\n');
                        }
                        case ControlInline -> {
                            if (ch.getCode() == 9) normal.append('\t');
                        }
                        case ControlExtend -> {
                            // 확장 부호는 문단의 컨트롤 목록과 차례로 짝을 이룬다(구역·단 정의도 하나씩 차지한다).
                            Control at = controls != null && control < controls.size() ? controls.get(control) : null;
                            control++;
                            if (at instanceof ControlTable table) {
                                lines.append(normal.toString());
                                normal.setLength(0);
                                hwpTable(table, lines);
                            }
                        }
                    }
                }
                lines.append(normal.toString());
            }
            lines.paragraphEnd();
        }
    }

    private static void hwpTable(ControlTable table, Lines lines) throws Exception {
        for (Row row : table.getRowList()) {
            lines.rowStart();
            for (Cell cell : row.getCellList()) {
                lines.cellStart();
                hwpParagraphs(cell.getParagraphList(), lines);
            }
            lines.rowEnd();
        }
    }

    // ---- 공통 ----

    /**
     * 문단·표를 줄로 모은다. 표의 행은 칸 둘 이상이면 칸마다 문단을 공백으로 이어 탭으로 가르고, 칸이 하나면 그 문단들을
     * 그대로 줄로 둔다. 표 안의 표는 바깥 칸의 글이 된다.
     */
    private static final class Lines {
        private final int max;
        private final StringBuilder out = new StringBuilder();
        private final List<List<StringBuilder>> rows = new ArrayList<>();
        /**
         * 지금까지 힙에 쌓은 것의 수. 표 안의 글은 행이 끝나야 {@code out} 으로 가므로 {@code out} 만 재면 한도 없이 자란다. 글이 없는
         * 행·칸·문단도 하나로 센다.
         */
        private long appended;

        Lines(int max) {
            this.max = max;
        }

        void append(String text) {
            if (text.isEmpty()) return;
            count(text.length());
            target().append(text);
        }

        void paragraphEnd() {
            count(1);
            target().append('\n');
        }

        void rowStart() {
            count(1);
            rows.add(new ArrayList<>());
        }

        void cellStart() {
            count(1);
            if (!rows.isEmpty()) rows.getLast().add(new StringBuilder());
        }

        /** 쌓기 전에 센다. */
        private void count(int added) {
            appended += added;
            if (appended > 2L * max + 2) throw new Limit();
        }

        void rowEnd() {
            if (rows.isEmpty()) return;
            List<StringBuilder> cells = rows.removeLast();
            StringBuilder joined = new StringBuilder();
            if (cells.size() == 1) {
                joined.append(cells.getFirst());
            } else {
                for (int i = 0; i < cells.size(); i++) {
                    if (i > 0) joined.append('\t');
                    joined.append(cells.get(i).toString().replace('\n', ' ').strip());
                }
            }
            if (!joined.isEmpty() && joined.charAt(joined.length() - 1) != '\n') joined.append('\n');
            target().append(joined);
        }

        private StringBuilder target() {
            if (rows.isEmpty()) return out;
            List<StringBuilder> cells = rows.getLast();
            if (cells.isEmpty()) cells.add(new StringBuilder());
            return cells.getLast();
        }

        String text() {
            return out.toString();
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        return bytes.length >= prefix.length && Arrays.equals(bytes, 0, prefix.length, prefix, 0, prefix.length);
    }

    private static int indexOf(byte[] bytes, byte[] needle) {
        for (int i = 0; i + needle.length <= bytes.length; i++) {
            if (Arrays.equals(bytes, i, i + needle.length, needle, 0, needle.length)) return i;
        }
        return -1;
    }

    /** 한도를 넘었다. 넘는 순간 읽기를 멈춘다. */
    private static final class Limit extends RuntimeException {
        Limit() {
            super(null, null, false, false);
        }
    }

    /** 이 파일은 읽지 않는다(형식 밖·암호·한글 97). */
    private static final class Refused extends RuntimeException {
        Refused(String cause) {
            super(cause, null, false, false);
        }
    }

    /**
     * 지금 스레드가 읽는 PDF 가 힙에 푼 스트림의 양. PDFBox 는 스트림을 푸는 자리에 상한을 받지 않아, 필터 표의 필터를 감싸 푼 크기를
     * 센다. 표는 JVM 에 하나지만 PDF 를 읽는 곳은 여기뿐이고, {@link #CURRENT} 가 없는 스레드에서는 그대로 푼다.
     */
    private static final class PdfLimits {
        private static final ThreadLocal<PdfLimits> CURRENT = new ThreadLocal<>();
        private static final Set<String> FONT_PROGRAMS = Set.of("Type1C", "CIDFontType0C", "OpenType");

        static {
            try {
                Field table = FilterFactory.class.getDeclaredField("filters");
                table.setAccessible(true);
                @SuppressWarnings("unchecked")
                Map<COSName, Filter> filters = (Map<COSName, Filter>) table.get(FilterFactory.INSTANCE);
                // 이름이 둘인 필터는 한 객체다. PDFBox 가 겹친 필터를 객체로 가려내므로 감싼 것도 하나로 둔다.
                Map<Filter, Filter> counted = new IdentityHashMap<>();
                filters.replaceAll((name, filter) -> counted.computeIfAbsent(filter, CountingFilter::new));
            } catch (ReflectiveOperationException moved) {
                throw new ExceptionInInitializerError(moved);
            }
        }

        private final Set<COSDictionary> objectStreams = Collections.newSetFromMap(new IdentityHashMap<>());
        private long objects;
        private long content;
        private long fonts;
        private boolean image;

        /** 한 쪽의 양을 새로 센다. */
        static void startPage(PDPage page) throws IOException {
            PdfLimits limits = CURRENT.get();
            limits.content = 0;
            limits.fonts = 0;
            COSBase contents = page.getCOSObject().getDictionaryObject(COSName.CONTENTS);
            if (contents instanceof COSStream stream && COSName.FLATE_DECODE.equals(stream.getFilters())) limits.countStreamed(stream);
            else if (contents instanceof COSStream stream) countPlain(stream);
            else if (contents instanceof COSArray streams) {
                for (int i = 0; i < streams.size(); i++) {
                    if (streams.getObject(i) instanceof COSStream stream) countPlain(stream);
                }
            }
        }

        /** 압축하지 않은 내용은 필터를 거치지 않아 적힌 크기로 센다. */
        static void countPlain(COSStream stream) {
            if (stream.getFilters() == null) CURRENT.get().addContent(stream.getLength());
        }

        /** 내용이 압축한 스트림 하나인 쪽은 PDFBox 가 필터 표를 거치지 않고 흘려 읽는다. 먼저 한 번 풀어 센다. */
        private void countStreamed(COSStream stream) throws IOException {
            byte[] buffer = new byte[64 * 1024];
            try (InputStream in = new FlateFilterDecoderStream(stream.createRawInputStream())) {
                int read;
                while ((read = in.read(buffer, 0, buffer.length)) > 0) {
                    addContent(read);
                }
            }
        }

        private void addContent(long bytes) {
            content += bytes;
            if (content > PDF_MAX_BYTES) throw new Refused("too_large");
        }

        /** 그림은 푸는 동안 픽셀 상한만큼 더 쓴다. 그림이라는 말은 파일이 아니라 그리는 쪽에게서 듣는다. */
        static void decodingImage(boolean decoding) {
            CURRENT.get().image = decoding;
        }

        private Counted count(OutputStream decoded, COSDictionary stream) {
            if (image) return new Counted(decoded, 4 * OCR_MAX_PIXELS, false);
            if (isObjectStream(stream)) return new Counted(decoded, PDF_MAX_BYTES - (objectStreams.contains(stream) ? 0 : objects), false);
            return isFont(stream) ? new Counted(decoded, PDF_MAX_BYTES - fonts, true) : new Counted(decoded, PDF_MAX_BYTES - content, false);
        }

        private void add(long bytes, COSDictionary stream) {
            if (image) return;
            if (!isObjectStream(stream)) {
                if (isFont(stream)) fonts += bytes;
                else content += bytes;
            } else if (objectStreams.add(stream)) {
                objects += bytes;
            }
        }

        /** 객체 묶음에 꼭 있어야 하는 두 칸. */
        private static boolean isObjectStream(COSDictionary stream) {
            return stream.containsKey(COSName.N) && stream.containsKey(COSName.FIRST);
        }

        private static boolean isFont(COSDictionary stream) {
            return stream.containsKey(COSName.LENGTH1) || FONT_PROGRAMS.contains(stream.getNameAsString(COSName.SUBTYPE, ""));
        }
    }

    private static final class CountingFilter extends Filter {
        private final Filter filter;

        CountingFilter(Filter filter) {
            this.filter = filter;
        }

        @Override
        public DecodeResult decode(InputStream encoded, OutputStream decoded, COSDictionary parameters, int index) throws IOException {
            return decode(encoded, decoded, parameters, index, DecodeOptions.DEFAULT);
        }

        @Override
        public DecodeResult decode(InputStream encoded, OutputStream decoded, COSDictionary parameters, int index, DecodeOptions options)
                throws IOException {
            PdfLimits limits = PdfLimits.CURRENT.get();
            if (limits == null) return filter.decode(encoded, decoded, parameters, index, options);
            Counted counted = limits.count(decoded, parameters);
            DecodeResult result = filter.decode(encoded, counted, parameters, index, options);
            limits.add(counted.written, parameters);
            return result;
        }

        @Override
        protected void encode(InputStream input, OutputStream encoded, COSDictionary parameters) throws IOException {
            filter.encode(input, encoded, parameters, 0);
        }
    }

    /** 쓴 바이트가 한도를 넘으면 멈추는 스트림. 글꼴은 {@link IOException} 으로 알린다 — PDFBox 가 그 글꼴 없이 이어 읽는다. */
    private static final class Counted extends OutputStream {
        private final OutputStream out;
        private final long max;
        private final boolean font;
        private long written;

        Counted(OutputStream out, long max, boolean font) {
            this.out = out;
            this.max = max;
            this.font = font;
        }

        @Override
        public void write(int value) throws IOException {
            count(1);
            out.write(value);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            count(length);
            out.write(bytes, offset, length);
        }

        private void count(int length) throws IOException {
            written += length;
            if (written <= max) return;
            if (font) throw new IOException("font too large");
            throw new Refused("too_large");
        }
    }

    /** 풀린 바이트가 한도를 넘으면 멈추는 스트림. */
    private static final class Bounded extends java.io.FilterInputStream {
        private long left;

        Bounded(InputStream in, long limit) {
            super(in);
            this.left = limit;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0 && --left < 0) throw new Refused("xml_too_large");
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0 && (left -= read) < 0) throw new Refused("xml_too_large");
            return read;
        }
    }
}
