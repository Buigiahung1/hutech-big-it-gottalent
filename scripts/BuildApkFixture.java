import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.US_ASCII;

/**
 * JDK 17: java scripts/BuildApkFixture.java <aapt2> <android.jar> <new-output-file>
 * Deliberately unsigned, with no components, methods, classes or instructions.
 * Only an AXML manifest and four unreferenced DEX strings. Never sign or install.
 */
public final class BuildApkFixture {
    private static final String MANIFEST = """
        <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="example.invalid.uth.fixturedemo">
            <uses-permission android:name="android.permission.BIND_ACCESSIBILITY_SERVICE"/>
            <uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW"/>
            <uses-permission android:name="android.permission.RECEIVE_SMS"/>
            <application android:hasCode="false" android:label="UTH - inert test only"/>
        </manifest>
        """;

    private static void map(ByteBuffer b,int type,int count,int offset) {
        b.putShort((short)type).putShort((short)0).putInt(count).putInt(offset);
    }

    // DEX 035: header, string_ids, string_data and map_list; all other sections absent.
    private static byte[] strings() throws Exception {
        var names = List.of("DexClassLoader","MediaProjection","performGlobalAction","setComponentEnabledSetting");
        int dataStart=112+4*names.size();
        var b=ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
        b.put("dex\n035\0".getBytes(US_ASCII));
        b.putInt(36,112).putInt(40,0x12345678).putInt(56,names.size()).putInt(60,112);
        b.position(dataStart);
        for(int i=0;i<names.size();i++){
            b.putInt(112+i*4,b.position());
            String name=names.get(i);
            b.put((byte)name.length()).put(name.getBytes(US_ASCII)).put((byte)0);
        }
        while(b.position()%4!=0)b.put((byte)0);
        int mapOffset=b.position();
        b.putInt(52,mapOffset).putInt(4);
        map(b,0,1,0);
        map(b,1,names.size(),112);
        map(b,0x2002,names.size(),dataStart);
        map(b,0x1000,1,mapOffset);
        b.putInt(32,b.position()).putInt(104,b.position()-dataStart).putInt(108,dataStart);
        // File-format fields required by the DEX specification, not a signature on the APK.
        var hash=MessageDigest.getInstance("SHA-1");
        hash.update(b.array(),32,b.position()-32);
        System.arraycopy(hash.digest(),0,b.array(),12,20);
        var sum=new Adler32();
        sum.update(b.array(),12,b.position()-12);
        b.putInt(8,(int)sum.getValue());
        return Arrays.copyOf(b.array(),b.position());
    }

    private static void put(ZipOutputStream zip,String name,byte[] bytes) throws IOException {
        ZipEntry e=new ZipEntry(name);
        e.setTimeLocal(java.time.LocalDateTime.of(2001,1,1,0,0));
        zip.putNextEntry(e);
        zip.write(bytes);
        zip.closeEntry();
    }

    public static void main(String[] args) throws Exception {
        if(args.length!=3)throw new IllegalArgumentException("aapt2 android.jar new-output-file");
        Path root=Files.createTempDirectory("uth-apk-demo-");
        Path xml=root.resolve("AndroidManifest.xml"), binary=root.resolve("manifest.zip");
        try {
            Files.writeString(xml,MANIFEST);
            int rc=new ProcessBuilder(args[0],"link","-I",args[1],"--manifest",xml.toString(),"-o",binary.toString())
                .inheritIO().start().waitFor();
            if(rc!=0)throw new IOException("aapt2: "+rc);
            try(ZipFile source=new ZipFile(binary.toFile());
                ZipOutputStream output=new ZipOutputStream(Files.newOutputStream(Path.of(args[2]),StandardOpenOption.CREATE_NEW))){
                put(output,"AndroidManifest.xml",source.getInputStream(source.getEntry("AndroidManifest.xml")).readAllBytes());
                put(output,"classes.dex",strings());
            }
            byte[] bytes=Files.readAllBytes(Path.of(args[2]));
            System.out.println("bytes="+bytes.length+" sha256="+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } finally {
            Files.deleteIfExists(binary);
            Files.deleteIfExists(xml);
            Files.deleteIfExists(root);
        }
    }
}
