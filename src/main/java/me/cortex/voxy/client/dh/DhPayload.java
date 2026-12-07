package me.cortex.voxy.client.dh;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

//The whole plugin message body as raw bytes, the dh protocol does its own framing
public record DhPayload(byte[] data) implements CustomPacketPayload {
    public static final Type<DhPayload> TYPE = new Type<>(Identifier.parse("distant_horizons:msg"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DhPayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeBytes(payload.data),
            buf -> {
                byte[] data = new byte[buf.readableBytes()];
                buf.readBytes(data);
                return new DhPayload(data);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
