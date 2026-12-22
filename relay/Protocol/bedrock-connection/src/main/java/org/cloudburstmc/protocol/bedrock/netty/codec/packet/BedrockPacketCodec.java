package org.cloudburstmc.protocol.bedrock.netty.codec.packet;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToMessageCodec;
import io.netty.util.internal.logging.InternalLogger;
import io.netty.util.internal.logging.InternalLoggerFactory;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.compat.BedrockCompat;
import org.cloudburstmc.protocol.bedrock.data.PacketRecipient;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Objects.requireNonNull;

public abstract class BedrockPacketCodec extends MessageToMessageCodec<ByteBuf, BedrockPacketWrapper> {
    private static final InternalLogger log = InternalLoggerFactory.getInstance(BedrockPacketCodec.class);
    public static final String NAME = "bedrock-packet-codec";

    private BedrockCodec codec = BedrockCompat.CODEC;
    private BedrockCodecHelper helper = codec.createHelper();

    private PacketRecipient inboundRecipient;

    @Override
    public void handlerAdded(ChannelHandlerContext ctx) throws Exception {
        PacketDirection attribute = ctx.channel().attr(PacketDirection.ATTRIBUTE).get();
        if (attribute != null) {
            this.inboundRecipient = attribute.getInbound();
        }
    }

    @Override
    protected final void encode(ChannelHandlerContext ctx, BedrockPacketWrapper msg, List<Object> out) throws Exception {
        if (msg.getPacketBuffer() != null) {
            // We have a pre-encoded packet buffer, just use that.
            out.add(msg.retain());
        } else {
            ByteBuf buf = ctx.alloc().buffer(128);
            try {
                BedrockPacket packet = msg.getPacket();
                msg.setPacketId(getPacketId(packet));
                encodeHeader(buf, msg);
                this.codec.tryEncode(helper, buf, packet);

                msg.setPacketBuffer(buf.retain());
                out.add(msg.retain());
            } catch (Throwable t) {
                if (log.isDebugEnabled()) {
                    log.debug("Error encoding packet {}", msg.getPacket(), t);
                }
                throw t;
            } finally {
                buf.release();
            }
        }
    }

    @Override
    protected final void decode(ChannelHandlerContext ctx, ByteBuf msg, List<Object> out) throws Exception {
        BedrockPacketWrapper wrapper = BedrockPacketWrapper.create();
        wrapper.setPacketBuffer(msg.retainedSlice());
        try {
            int index = msg.readerIndex();
            this.decodeHeader(msg, wrapper);
            wrapper.setHeaderLength(msg.readerIndex() - index);
            int bodyStart = msg.readerIndex();
            try {
                wrapper.setPacket(this.codec.tryDecode(helper, msg, wrapper.getPacketId(), this.inboundRecipient));
            } catch (Throwable failure) {
                // A relay must not swallow packets it cannot read: that leaves the player stuck forever.
                wrapper.setPacket(recover(msg, bodyStart, wrapper.getPacketId(), failure));
            }
            out.add(wrapper.retain());
        } catch (Throwable t) {
            if (log.isDebugEnabled()) {
                log.debug("Failed to decode packet", t);
            }
            throw t;
        } finally {
            wrapper.release();
        }
    }

    /** Packet ids whose failure was already reported (keeps the log readable). */
    private static final Set<Integer> REPORTED_FAILURES = ConcurrentHashMap.newKeySet();

    /** Older layouts, newest first. Built lazily so a problem here can never break normal decoding. */
    private static final class Fallbacks {
        static final List<BedrockCodec> CODECS = build();

        private static List<BedrockCodec> build() {
            List<BedrockCodec> list = new ArrayList<>();
            try {
                list.add(org.cloudburstmc.protocol.bedrock.codec.v1001.Bedrock_v1001.CODEC);
                list.add(org.cloudburstmc.protocol.bedrock.codec.v975.Bedrock_v975.CODEC);
                list.add(org.cloudburstmc.protocol.bedrock.codec.v944.Bedrock_v944.CODEC);
                list.add(org.cloudburstmc.protocol.bedrock.codec.v924.Bedrock_v924.CODEC);
                list.add(org.cloudburstmc.protocol.bedrock.codec.v898.Bedrock_v898.CODEC);
            } catch (Throwable ignored) {
                // keep whatever could be built
            }
            return list;
        }
    }

    private BedrockPacket recover(ByteBuf msg, int bodyStart, int packetId, Throwable failure) {
        // Where the reader stopped when the codec gave up (relative to the start of the body).
        final int failedAt = msg.readerIndex() - bodyStart;
        final int bodyLength = msg.writerIndex() - bodyStart;
        String detail = null;
        if (REPORTED_FAILURES.add(-packetId - 1)) {
            StringBuilder sb = new StringBuilder();
            Throwable cause = failure;
            int depth = 0;
            while (cause != null && depth < 8) {
                String message = String.valueOf(cause.getMessage()).split("\\n")[0];
                if (message.length() > 160) {
                    message = message.substring(0, 160) + "...";
                }
                sb.append("\n  cause[").append(depth).append("]: ").append(cause.getClass().getName())
                        .append(": ").append(message);
                StackTraceElement[] trace = cause.getStackTrace();
                for (int i = 0; i < Math.min(5, trace.length); i++) {
                    sb.append("\n      at ").append(trace[i]);
                }
                cause = cause.getCause() == cause ? null : cause.getCause();
                depth++;
            }
            int from = Math.max(0, failedAt - 24);
            int len = Math.min(64, bodyLength - from);
            sb.append("\n  reader stopped at byte ").append(failedAt).append(" of ").append(bodyLength);
            if (len > 0) {
                sb.append("\n  bytes around that position: ").append(ByteBufUtil.hexDump(msg, bodyStart + from, len));
            }
            detail = sb.toString();
        }
        if (detail != null) {
            System.out.println("Packet " + packetId + " decode failure details:" + detail);
        }
        // 1) Some servers (and version translators) still send the layout of an older version.
        //    Decode with that layout; the packet is then re-encoded with the layout this client expects.
        try {
            for (BedrockCodec fallback : Fallbacks.CODECS) {
                if (fallback.getProtocolVersion() == this.codec.getProtocolVersion()) {
                    continue;
                }
                try {
                    msg.readerIndex(bodyStart);
                    BedrockPacket packet = fallback.tryDecode(fallback.createHelper(), msg, packetId, this.inboundRecipient);
                    if (!msg.isReadable()) {
                        if (REPORTED_FAILURES.add(packetId)) {
                            System.out.println("Packet " + packetId + " (" + packet.getClass().getSimpleName()
                                    + ") does not match codec " + this.codec.getProtocolVersion()
                                    + ", decoded with the layout of " + fallback.getProtocolVersion());
                        }
                        return packet;
                    }
                } catch (Throwable ignored) {
                    // try the next layout
                }
            }
        } catch (Throwable ignored) {
            // fall through to raw forwarding
        }

        // 2) Forward the bytes untouched so the client can still read the packet itself.
        msg.readerIndex(bodyStart);
        int length = msg.readableBytes();
        if (REPORTED_FAILURES.add(packetId)) {
            int head = Math.min(48, length);
            int tail = Math.min(160, length);
            System.out.println("Packet " + packetId + " could not be decoded with codec "
                    + this.codec.getProtocolVersion() + " (" + failure.getClass().getSimpleName() + ": "
                    + String.valueOf(failure.getMessage()).split("\n")[0] + "), forwarding " + length + " raw bytes");
            System.out.println("  RAW head: " + ByteBufUtil.hexDump(msg, bodyStart, head));
            System.out.println("  RAW tail: " + ByteBufUtil.hexDump(msg, bodyStart + length - tail, tail));
        }
        UnknownPacket raw = new UnknownPacket();
        raw.setPacketId(packetId);
        raw.setPayload(msg.readRetainedSlice(length));
        return raw;
    }

    public abstract void encodeHeader(ByteBuf buf, BedrockPacketWrapper msg);

    public abstract void decodeHeader(ByteBuf buf, BedrockPacketWrapper msg);

    public final int getPacketId(BedrockPacket packet) {
        if (packet instanceof UnknownPacket) {
            return ((UnknownPacket) packet).getPacketId();
        }
        return this.codec.getPacketDefinition(packet.getClass()).id();
    }

    public final void setCodec(BedrockCodec codec) {
        this.codec = requireNonNull(codec, "Codec cannot be null");
        this.helper = codec.createHelper();
    }

    public final BedrockCodec getCodec() {
        return codec;
    }

    public BedrockCodecHelper getHelper() {
        return helper;
    }
}
