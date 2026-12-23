/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.network.channel;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.common.util.VarInts;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Reads and writes Netty buffers in the byte order of either edition.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class ByteBufCodec implements MessageCodec<MessageBuffer.Wrapped<ByteBuf>> {
    /**
     * As used by Java Edition.
     */
    public static final ByteBufCodec BIG_ENDIAN = new ByteBufCodec(false);
    /**
     * As used by Bedrock Edition.
     */
    public static final ByteBufCodec LITTLE_ENDIAN = new ByteBufCodec(true);

    private final boolean littleEndian;

    @Override
    public boolean readBoolean(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return buffer.buffer().readBoolean();
    }

    @Override
    public byte readByte(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return buffer.buffer().readByte();
    }

    @Override
    public short readShort(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return littleEndian ? buffer.buffer().readShortLE() : buffer.buffer().readShort();
    }

    @Override
    public int readInt(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return littleEndian ? buffer.buffer().readIntLE() : buffer.buffer().readInt();
    }

    @Override
    public float readFloat(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return littleEndian ? buffer.buffer().readFloatLE() : buffer.buffer().readFloat();
    }

    @Override
    public double readDouble(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return littleEndian ? buffer.buffer().readDoubleLE() : buffer.buffer().readDouble();
    }

    @Override
    public long readLong(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return littleEndian ? buffer.buffer().readLongLE() : buffer.buffer().readLong();
    }

    @Override
    public int readVarInt(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return VarInts.readInt(buffer.buffer());
    }

    @Override
    public int readUnsignedVarInt(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return VarInts.readUnsignedInt(buffer.buffer());
    }

    @Override
    public long readVarLong(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return VarInts.readLong(buffer.buffer());
    }

    @Override
    public long readUnsignedVarLong(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return VarInts.readUnsignedLong(buffer.buffer());
    }

    @Override
    public String readString(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return readString(buffer, Integer.MAX_VALUE);
    }

    @Override
    public String readString(MessageBuffer.Wrapped<ByteBuf> buffer, int maxLength) {
        int bytes = readUnsignedVarInt(buffer);
        int bytesLeft = buffer.buffer().readableBytes();
        // Negative if the length doesn't fit in an int
        if (bytes < 0 || bytes > bytesLeft) {
            throw new IllegalArgumentException("String of " + Integer.toUnsignedString(bytes) + " bytes exceeds the " + bytesLeft + " bytes left");
        }

        String value = buffer.buffer().readCharSequence(bytes, StandardCharsets.UTF_8).toString();
        if (value.length() > maxLength) {
            throw new IllegalArgumentException("String of " + value.length() + " characters exceeds the maximum of " + maxLength);
        }
        return value;
    }

    @Override
    public UUID readUuid(MessageBuffer.Wrapped<ByteBuf> buffer) {
        return new UUID(readLong(buffer), readLong(buffer));
    }

    @Override
    public void writeBoolean(MessageBuffer.Wrapped<ByteBuf> buffer, boolean value) {
        buffer.buffer().writeBoolean(value);
    }

    @Override
    public void writeByte(MessageBuffer.Wrapped<ByteBuf> buffer, byte value) {
        buffer.buffer().writeByte(value);
    }

    @Override
    public void writeShort(MessageBuffer.Wrapped<ByteBuf> buffer, short value) {
        if (littleEndian) {
            buffer.buffer().writeShortLE(value);
        } else {
            buffer.buffer().writeShort(value);
        }
    }

    @Override
    public void writeInt(MessageBuffer.Wrapped<ByteBuf> buffer, int value) {
        if (littleEndian) {
            buffer.buffer().writeIntLE(value);
        } else {
            buffer.buffer().writeInt(value);
        }
    }

    @Override
    public void writeFloat(MessageBuffer.Wrapped<ByteBuf> buffer, float value) {
        writeInt(buffer, Float.floatToRawIntBits(value));
    }

    @Override
    public void writeDouble(MessageBuffer.Wrapped<ByteBuf> buffer, double value) {
        writeLong(buffer, Double.doubleToRawLongBits(value));
    }

    @Override
    public void writeLong(MessageBuffer.Wrapped<ByteBuf> buffer, long value) {
        if (littleEndian) {
            buffer.buffer().writeLongLE(value);
        } else {
            buffer.buffer().writeLong(value);
        }
    }

    @Override
    public void writeVarInt(MessageBuffer.Wrapped<ByteBuf> buffer, int value) {
        VarInts.writeInt(buffer.buffer(), value);
    }

    @Override
    public void writeUnsignedVarInt(MessageBuffer.Wrapped<ByteBuf> buffer, int value) {
        VarInts.writeUnsignedInt(buffer.buffer(), value);
    }

    @Override
    public void writeVarLong(MessageBuffer.Wrapped<ByteBuf> buffer, long value) {
        VarInts.writeLong(buffer.buffer(), value);
    }

    @Override
    public void writeUnsignedVarLong(MessageBuffer.Wrapped<ByteBuf> buffer, long value) {
        VarInts.writeUnsignedLong(buffer.buffer(), value);
    }

    @Override
    public void writeString(MessageBuffer.Wrapped<ByteBuf> buffer, String value) {
        writeUnsignedVarInt(buffer, ByteBufUtil.utf8Bytes(value));
        ByteBufUtil.writeUtf8(buffer.buffer(), value);
    }

    @Override
    public void writeUuid(MessageBuffer.Wrapped<ByteBuf> buffer, UUID uuid) {
        writeLong(buffer, uuid.getMostSignificantBits());
        writeLong(buffer, uuid.getLeastSignificantBits());
    }

    @Override
    public MessageBuffer.Wrapped<ByteBuf> createBuffer() {
        return new ByteBufMessageBuffer(this, Unpooled.buffer());
    }

    /**
     * Copies the data, so the buffer can be written to as well.
     */
    @Override
    public MessageBuffer.Wrapped<ByteBuf> createBuffer(byte[] data) {
        return new ByteBufMessageBuffer(this, Unpooled.buffer(data.length).writeBytes(data));
    }
}
