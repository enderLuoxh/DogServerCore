package local;
import org.cloudburstmc.math.vector.Vector3f;
import org.geysermc.event.PostOrder;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostInitializeEvent;
import org.geysermc.geyser.platform.spigot.shaded.net.kyori.adventure.key.Key;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.util.SoundUtils;

public final class SoundProbe implements Extension {
    @Subscribe(postOrder = PostOrder.LAST)
    public void loaded(GeyserPostInitializeEvent event) {
        Key id = Key.key("farmersdelight:block.cabinet.open");
        String expected = "ce.sound.971d73e701aed7573672383fc934c1cc7dfb09c6";
        var mapping = Registries.SOUNDS.get(id);
        if (mapping == null || !mapping.sound().equals(expected)) throw new AssertionError("missing cabinet mapping");
        var position = Vector3f.from(1, 65, 3);
        var packet = SoundUtils.translatePlaySound(id, position, 0.75f, 1.25f);
        if (!packet.getSound().equals(expected) || packet.getVolume()!=0.75f || packet.getPitch()!=1.25f
                || !position.equals(packet.getPosition())) throw new AssertionError("cabinet sound packet");
        var original = Registries.SOUNDS.get(Key.key("block.metal.break"));
        var alias = Registries.SOUNDS.get(Key.key("replaced.block.metal.break"));
        if (original == null || alias != original) throw new AssertionError("metal alias");
        int events = 0, aliases = 0, wire = 0;
        try (var input = SoundProbe.class.getResourceAsStream("/local-fixture.tsv");
             var reader = new java.io.BufferedReader(new java.io.InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8))) {
            for (String line; (line=reader.readLine())!=null;) {
                var fields = line.split("\t");
                var javaId = Key.key(fields[1]);
                var registered = Registries.SOUNDS.get(javaId);
                if (registered==null) throw new AssertionError("missing " + javaId);
                if (fields[0].equals("aliases")) {
                    var target=Registries.SOUNDS.get(Key.key(fields[2]));
                    if (target != null ? target != registered : !registered.sound().equals(fields[2]))
                        throw new AssertionError("wrong alias " + javaId);
                    aliases++;
                    continue;
                }
                events++;
                var sound = SoundUtils.translatePlaySound(javaId, position, 0.75f, 1.25f);
                for (int protocol : org.geysermc.geyser.network.bedrock.GameProtocol.SUPPORTED_BEDROCK_PROTOCOLS) {
                    var codec = org.geysermc.geyser.network.bedrock.GameProtocol.getBedrockCodec(protocol);
                    var buf = io.netty.buffer.Unpooled.buffer();
                    try {
                        var helper = codec.createHelper();
                        codec.tryEncode(helper,buf,sound);
                        var result = (org.cloudburstmc.protocol.bedrock.packet.PlaySoundPacket)
                                codec.tryDecode(helper,buf,codec.getPacketDefinition(sound.getClass()).getId());
                        if (!result.getSound().equals(fields[2]) || result.getPitch()!=1.25f || result.getVolume()!=0.75f
                                || !position.equals(result.getPosition())) throw new AssertionError("wire " + javaId);
                        wire++;
                    } finally { buf.release(); }
                }
            }
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        logger().info("LOCAL_SOUND_MATRIX events=" + events + " aliases=" + aliases + " wire=" + wire);
        logger().info("LOCAL_SOUND_PASS registry, cabinet PlaySoundPacket name/volume/pitch/position, vanilla alias");
    }
}