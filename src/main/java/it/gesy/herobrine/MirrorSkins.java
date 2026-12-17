package it.gesy.herobrine;

import com.google.gson.JsonParser;
import org.bukkit.configuration.ConfigurationSection;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Only the worker touches disk or MineSkin. The controller reads immutable pairs. */
final class MirrorSkins {
    record Signed(String value, String signature) {
        Signed {
            if (value.isBlank() || signature.isBlank()) throw new IllegalArgumentException("Empty texture");
        }
    }
    record Pair(Signed normal, Signed corrupted, boolean layered) {
        Pair(Signed normal, Signed corrupted) { this(normal,corrupted,false); }
        static Pair layered(Signed texture) { return new Pair(texture,texture,true); }
        UUID profileId(UUID owner, boolean reveal) {
            if (layered) reveal=false;
            String texture = (reveal ? corrupted : normal).value();
            String key = "HerobrineLegend/mirror/" + owner + "/" + reveal + "/" + texture;
            return UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }
    private final Map<String,Pair> ready = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HerobrineLegend-skins");
        t.setDaemon(true);
        return t;
    });
    private final Path folder;
    private final java.util.logging.Logger log;
    private Future<?> job;
    private volatile Set<String> loading = Set.of();
    boolean pending(String name) {
        return job != null && !job.isDone() && (loading == null ||
                loading.contains(name.toLowerCase(Locale.ROOT)));
    }
    private volatile long generation;
    private long nextRequest;

    MirrorSkins(HerobrineLegendPlugin plugin) {
        folder = plugin.getDataFolder().toPath().resolve("skins");
        log = plugin.getLogger();
        reload(plugin);
    }
    Pair get(String name) { return ready.get(name.toLowerCase(Locale.ROOT)); }
    void close() { generation++; worker.shutdownNow(); ready.clear(); }

    void reload(HerobrineLegendPlugin plugin) {
        long version = ++generation;
        if (job != null) job.cancel(true);
        ready.clear();
        loading = Set.of();
        var config = plugin.getConfig();
        if (!config.getBoolean("doppelganger.enabled", true)) return;
        boolean upload = config.getBoolean("doppelganger.upload-to-mineskin", true);
        Layout layout = Layout.load(config);
        int protocol = com.github.retrooper.packetevents.PacketEvents.getAPI()
                .getServerManager().getVersion().getProtocolVersion();
        boolean layers = !config.getBoolean("doppelganger.basic-packets",false)
                && MirrorReplay.skinIndex(protocol,protocol)>=0;
        loading = null;
        job = worker.submit(() -> {
            try {
                Files.createDirectories(folder.resolve("corrupted"));
                Files.createDirectories(folder.resolve("cache"));
                try (var files = Files.list(folder)) {
                    var inputs = files.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
                            .filter(f -> f.getFileName().toString().matches("(?i)[a-z0-9_]{1,16}[.]png")).toList();
                    Set<String> queue = ConcurrentHashMap.newKeySet();
                    for (Path file : inputs) {
                        String n = file.getFileName().toString();
                        queue.add(n.substring(0,n.length()-4).toLowerCase(Locale.ROOT));
                    }
                    if (generation != version) return;
                    loading = queue;
                    for (Path file : inputs) {
                        if (generation != version) return;
                        String filename = file.getFileName().toString();
                        String name = filename.substring(0, filename.length()-4).toLowerCase(Locale.ROOT);
                        try {
                            if (Files.size(file) > 1024*1024) throw new IOException("PNG too large");
                            BufferedImage original = read(Files.readAllBytes(file));
                            byte[] normal = png(original);
                            Eyes eyes = layout.resolve(original,name);
                            byte[] dark = png(corrupt(original, eyes));
                            Files.write(folder.resolve("corrupted").resolve(filename), dark);
                            Pair textures;
                            if (layers) {
                                try {
                                    textures = Pair.layered(sign(png(layered(original,eyes)), upload));
                                } catch (IOException failure) {
                                    log.warning("Eye layer unavailable for "+name+": "+failure.getMessage()
                                            +". Checking cached profiles.");
                                    textures = new Pair(sign(normal,false),sign(dark,false));
                                }
                            } else {
                                textures = new Pair(sign(normal,upload),sign(dark,upload));
                            }
                            if (generation != version) return;
                            ready.put(name, textures);
                            log.info("Doppelganger ready: " + name + " eyes=" + eyes.width()+"x"+eyes.height()+" row="+eyes.row()+" layered="+textures.layered());
                        } catch (InterruptedException stopped) { return; }
                        catch (Exception e) { log.warning("Doppelganger skipped " + filename + ": " + e.getMessage()); }
                        finally { queue.remove(name); }
                    }
                }
            } catch (IOException e) { log.warning("Skin directory: " + e.getMessage()); }
        });
    }

    static BufferedImage read(byte[] bytes) throws IOException {
        var reader = ImageIO.getImageReadersByFormatName("png").next();
        try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(in);
            int h = reader.getHeight(0);
            if (reader.getWidth(0) != 64 || (h != 64 && h != 32))
                throw new IOException("Use a 64x64 or 64x32 PNG");
            return reader.read(0);
        } finally { reader.dispose(); }
    }
    record Eyes(int width, int height, int row, int column) {
        Eyes override(ConfigurationSection section) {
            if (section == null) return this;
            return new Eyes(section.getInt("eye-width",width), section.getInt("eye-height",height),
                    section.getInt("eye-row",row),section.getInt("eye-column",column));
        }
        void validate() {
            if (width<1 || height<1 || column<0 || row<0 || width>4 || height>8
                    || column>4-width || row>8-height)
                throw new IllegalArgumentException("Eye rectangles must fit each half of the 8x8 face");
        }
    }

    record Layout(Eyes defaults, Map<String,Eyes> players, boolean automatic) {
        Eyes resolve(BufferedImage image, String name) {
            Eyes fallback = forPlayer(name);
            if (!automatic || players.containsKey(name.toLowerCase(Locale.ROOT))) return fallback;
            return detect(image,fallback);
        }
        Eyes forPlayer(String name) { return players.getOrDefault(name.toLowerCase(Locale.ROOT), defaults); }
        static Layout load(ConfigurationSection config) {
            Eyes base = new Eyes(2,2,config.getInt("doppelganger.eye-row",4),1)
                    .override(config.getConfigurationSection("skin-corruption"));
            Map<String,Eyes> settings = new HashMap<>();
            var legacy = config.getConfigurationSection("doppelganger.eye-rows");
            if (legacy != null) for (String key : legacy.getKeys(false)) {
                settings.put(key.toLowerCase(Locale.ROOT),new Eyes(base.width(),base.height(),
                        legacy.getInt(key,base.row()),base.column()));
            }
            var players = config.getConfigurationSection("skin-corruption.players");
            if (players != null) for (String key : players.getKeys(false)) {
                String name = key.toLowerCase(Locale.ROOT);
                settings.put(name,settings.getOrDefault(name,base).override(players.getConfigurationSection(key)));
            }
            return new Layout(base, Map.copyOf(settings),config.getBoolean("skin-corruption.auto-detect",true));
        }
    }

    // On a standard 8x8 face, eyes are two mirrored two-pixel bands.
    // Compare both bands to the bridge of the nose, rejecting continuous hair
    // and isolated marks. Return the configured rectangle if evidence is weak.
    private static double distance(int a, int b) {
        int r=((a>>16)&255)-((b>>16)&255), g=((a>>8)&255)-((b>>8)&255), b0=(a&255)-(b&255);
        return Math.sqrt(.30*r*r+.55*g*g+.15*b0*b0);
    }
    private static double eyeScore(BufferedImage image, int row) {
        int[] c = new int[8];
        for (int x=0;x<8;x++) c[x]=image.getRGB(8+x,8+row);
        double bridge = distance(c[3],c[4]);
        if (bridge>65) return 0;
        double left = Math.min(distance(c[1],c[3]),distance(c[2],c[3]));
        double right = Math.min(distance(c[5],c[4]),distance(c[6],c[4]));
        double contrast = Math.min(left,right);
        if (contrast<23) return 0;
        double texture = Math.min(distance(c[1],c[2]),distance(c[5],c[6]));
        double symmetry = (distance(c[1],c[6])+distance(c[2],c[5]))/2;
        boolean continuous = distance(c[0],c[1])<18 && distance(c[7],c[6])<18;
        if (texture<18 && continuous) return 0;
        return Math.min(contrast,85) + Math.min(texture,85) - .3*symmetry - .25*bridge;
    }

    private static double light(int rgb) {
        return .30*((rgb>>16)&255)+.55*((rgb>>8)&255)+.15*(rgb&255);
    }

    private static boolean whiteCorners(BufferedImage image,int row) {
        for(int x : new int[]{9,14}) {
            int outer=image.getRGB(x,row+8), inner=image.getRGB(x==9?10:13,row+8);
            if (distance(outer,0xffffff)>32 || distance(outer,inner)<28) return false;
        }
        return true;
    }

    private static boolean tallEyes(BufferedImage image,int top) {
        // A dark two-pixel lid, then two shaded iris rows on both sides.
        for(int x : new int[]{9,14}) {
            int step=x==9?1:-1, y=8+top;
            int lid=image.getRGB(x,y);
            if(distance(lid,image.getRGB(x+step,y))>18
                    || light(image.getRGB(x+2*step,y))-light(lid)<36) return false;
            for(int j=1;j<=2;j++) {
                int outer=image.getRGB(x,y+j);
                if (light(outer)-light(image.getRGB(x+step,y+j))<16
                        || light(outer)-light(image.getRGB(x,y+j-1))<15) return false;
            }
        }
        return true;
    }

    static Eyes detect(BufferedImage image, Eyes fallback) {
        if (fallback.width()!=2 || fallback.column()!=1) return fallback;
        for(int top:new int[]{4,3}) if(tallEyes(image,top)) return new Eyes(2,3,top,1);
        // Heterochromia and shadows across the nose can defeat a symmetry score.
        if (whiteCorners(image,4)) {
            int top=whiteCorners(image,3)?3:4, bottom=4;
            while(bottom<6 && whiteCorners(image,bottom+1)) bottom++;
            if(bottom-top<3) return new Eyes(2,bottom-top+1,top,1);
        }
        if(light(image.getRGB(9,12))<20 && light(image.getRGB(14,12))<20
                && light(image.getRGB(10,12))>55 && light(image.getRGB(13,12))>55
                && distance(image.getRGB(10,12),image.getRGB(11,12))<18
                && distance(image.getRGB(13,12),image.getRGB(12,12))<18)
            return new Eyes(2,1,4,1);
        double[] scores = new double[8];
        int center=4;
        for(int y=2;y<=6;y++) scores[y]=eyeScore(image,y);
        for(int y=3;y<=5;y++)
            if(scores[y]-12*Math.abs(y-4)>scores[center]-12*Math.abs(center-4)) center=y;
        if (scores[center]<45) return fallback;
        int first=center, last=center;
        while (last-first<2) {
            double up=scores[first-1], down=scores[last+1];
            if (Math.max(up,down)<30) break;
            if (up>=down) first--; else last++;
        }
        // Four or more contiguous strong rows usually mean a mask or hairstyle.
        if (scores[first-1]>=30 || scores[last+1]>=30) return fallback;
        return new Eyes(2,last-first+1,first,1);
    }

    // Bake the visible head into the base once. Reserve the hat bit for the eyes.
    static BufferedImage layered(BufferedImage source, Eyes eyes) {
        eyes.validate();
        int h=source.getHeight();
        BufferedImage out=new BufferedImage(64,h,BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0,0,64,h,source.getRGB(0,0,64,h,null,0,64),0,64);
        boolean legacyOpaque=h==32;
        for(int y=0;y<16 && legacyOpaque;y++) for(int x=32;x<64;x++)
            if((source.getRGB(x,y)>>>24)<128) legacyOpaque=false;
        var g=out.createGraphics();
        try {
            if(!legacyOpaque) {
                g.drawImage(source,0,8,32,16,32,8,64,16,null);
                g.drawImage(source,8,0,24,8,40,0,56,8,null);
            }
            g.setComposite(java.awt.AlphaComposite.Clear);
            g.fillRect(32,0,32,16);
            g.setComposite(java.awt.AlphaComposite.Src);
            g.setColor(java.awt.Color.WHITE);
            for(int x:new int[]{40+eyes.column(),48-eyes.column()-eyes.width()})
                g.fillRect(x,8+eyes.row(),eyes.width(),eyes.height());
        } finally { g.dispose(); }
        return out;
    }

    static BufferedImage corrupt(BufferedImage source, Eyes eyes) {
        eyes.validate();
        int h = source.getHeight();
        BufferedImage copy = new BufferedImage(64,h,BufferedImage.TYPE_INT_ARGB);
        copy.setRGB(0,0,64,h,source.getRGB(0,0,64,h,null,0,64),0,64);
        for (int dy=0; dy<eyes.height(); dy++) {
            int y = 8 + eyes.row() + dy;
            for (int dx=0; dx<eyes.width(); dx++) {
                int left = eyes.column() + dx;
                for (int x : new int[]{8+left,15-left}) {
                    copy.setRGB(x,y,0xffffffff);
                    copy.setRGB(x+32,y,0); // Clear only the overlay above the eyes.
                }
            }
        }
        return copy;
    }
    static byte[] png(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image,"png",out);
        return out.toByteArray();
    }
    static Signed parse(String json) {
        var data = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("skin")
                .getAsJsonObject("texture").getAsJsonObject("data");
        return new Signed(data.get("value").getAsString(), data.get("signature").getAsString());
    }
    private Signed sign(byte[] png, boolean upload) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png));
        Path path = folder.resolve("cache").resolve(hash + ".json");
        if (Files.exists(path)) {
            try { return parse(Files.readString(path)); }
            catch (RuntimeException invalid) { log.warning("Invalid cached texture: " + hash); }
        }
        if (!upload) throw new IOException("No cached pair. Set doppelganger.upload-to-mineskin to true and reload to sign PNGs using MineSkin.");
        long wait = nextRequest - System.currentTimeMillis();
        if (wait > 0) Thread.sleep(wait);
        String boundary = "hl" + UUID.randomUUID();
        String start = "--"+boundary+"\r\nContent-Disposition: form-data; name=\"visibility\"\r\n\r\nunlisted\r\n--"
            +boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n";
        var builder = HttpRequest.newBuilder(URI.create("https://api.mineskin.org/v2/generate"))
            .timeout(Duration.ofSeconds(75)).header("User-Agent","HerobrineLegend/0.4.5-dev5")
            .header("Content-Type","multipart/form-data; boundary="+boundary);
        String key = System.getenv("MINESKIN_API_KEY");
        if (key != null && !key.isBlank()) builder.header("Authorization","Bearer "+key.trim());
        var request = builder.POST(HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(start),
            HttpRequest.BodyPublishers.ofByteArray(png),HttpRequest.BodyPublishers.ofString("\r\n--"+boundary+"--\r\n"))).build();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            for (int attempt=0; attempt<3; attempt++) {
                var response = client.send(request,HttpResponse.BodyHandlers.ofString());
                nextRequest = System.currentTimeMillis()+10000;
                if (response.statusCode()==429 && attempt<2) {
                    long seconds = response.headers().firstValueAsLong("Retry-After").orElse(30);
                    Thread.sleep(Math.clamp(seconds,10,300)*1000L);
                    continue;
                }
                if (response.statusCode()!=200) throw new IOException("MineSkin HTTP "+response.statusCode());
                Signed texture = parse(response.body());
                Files.writeString(path,response.body());
                return texture;
            }
        }
        throw new IOException("MineSkin rate limit");
    }
}
