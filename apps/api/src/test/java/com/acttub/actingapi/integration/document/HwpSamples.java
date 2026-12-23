package com.acttub.actingapi.integration.document;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.DirectoryEntry;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.DocumentEntry;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.DocumentInputStream;
import kr.dogfoot.hwplib.org.apache.poi.poifs.filesystem.POIFSFileSystem;
import kr.dogfoot.hwplib.util.binary.Obfuscation;

public final class HwpSamples {
    private HwpSamples() {
    }

    /** hwplib 1.1.11 이 제자리를 도는 파일. 문단 안에 크기 0 인 모르는 레코드가 있으면 문단 읽기가 다음 레코드로 가지 못한다. */
    public static Path endless(Path target) throws IOException {
        return withTail(target, record(1, 0), record(1, 4));
    }

    static Path withLeftoverRecord(Path target) throws IOException {
        return withTail(target, record(0, 4));
    }

    /** rooftop.hwp 의 본문을 암호화한 배포용 문서. 열쇠는 본문(ViewText) 앞 256바이트에 섞여 있다. */
    static Path distribution(Path target) throws Exception {
        try (InputStream in = HwpSamples.class.getResourceAsStream("/script-files/rooftop.hwp")) {
            POIFSFileSystem fs = new POIFSFileSystem(in);
            byte[] header = fs.createDocumentInputStream("FileHeader").readAllBytes();
            header[36] |= 4;
            fs.getRoot().getEntry("FileHeader").delete();
            fs.getRoot().createDocument("FileHeader", new ByteArrayInputStream(header));
            byte[] keyed = new byte[256];
            Obfuscation.transform(keyed);
            Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(new byte[16], "AES"));
            DirectoryEntry sections = (DirectoryEntry) fs.getRoot().getEntry("BodyText");
            ByteArrayOutputStream section = new ByteArrayOutputStream();
            section.write(new byte[4]);
            section.write(keyed);
            section.write(cipher.doFinal(new DocumentInputStream((DocumentEntry) sections.getEntry("Section0")).readAllBytes()));
            fs.getRoot().createDirectory("ViewText").createDocument("Section0", new ByteArrayInputStream(section.toByteArray()));
            // 본문을 ViewText 에서 읽는지 가리려고 암호 없는 본문은 뺀다.
            sections.getEntry("Section0").delete();
            try (var out = Files.newOutputStream(target)) {
                fs.writeFilesystem(out);
            }
        }
        return target;
    }

    /** 모르는 태그(1023)의 레코드. 머리는 태그 10비트, 수준 10비트, 크기 12비트다. */
    private static byte[] record(int level, int size) {
        return ByteBuffer.allocate(4 + size).order(ByteOrder.LITTLE_ENDIAN).putInt(1023 | level << 10 | size << 20).array();
    }

    private static Path withTail(Path target, byte[]... records) throws IOException {
        try (InputStream in = HwpSamples.class.getResourceAsStream("/script-files/rooftop.hwp")) {
            POIFSFileSystem fs = new POIFSFileSystem(in);
            DirectoryEntry sections = (DirectoryEntry) fs.getRoot().getEntry("BodyText");
            byte[] section;
            try (InputStream inflated = new InflaterInputStream(
                    new DocumentInputStream((DocumentEntry) sections.getEntry("Section0")), new Inflater(true))) {
                section = inflated.readAllBytes();
            }
            ByteArrayOutputStream deflated = new ByteArrayOutputStream();
            try (var out = new DeflaterOutputStream(deflated, new Deflater(9, true))) {
                out.write(section);
                for (byte[] record : records) out.write(record);
            }
            sections.getEntry("Section0").delete();
            sections.createDocument("Section0", new ByteArrayInputStream(deflated.toByteArray()));
            try (var out = Files.newOutputStream(target)) {
                fs.writeFilesystem(out);
            }
        }
        return target;
    }
}
