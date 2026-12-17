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
    record Pair(Signed normal, Signed corrupted) {}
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
                            byte[] dark = png(corrupt(original, layout.forPlayer(name)));
                            Files.write(folder.resolve("corrupted").resolve(filename), dark);
                            Signed a = sign(normal, upload);
                            Signed b = sign(dark, upload);
                            if (generation != version) return;
                            ready.put(name, new Pair(a,b));
                            log.info("Doppelganger ready: " + name);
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

    record Layout(Eyes defaults, Map<String,Eyes> players) {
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
            return new Layout(base, Map.copyOf(settings));
        }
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
            .timeout(Duration.ofSeconds(75)).header("User-Agent","HerobrineLegend/0.4.5-dev4")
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
