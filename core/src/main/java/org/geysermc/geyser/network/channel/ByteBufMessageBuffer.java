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
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.MessageBuffer;

/**
 * A Netty buffer that is read and written with the given codec.
 */
record ByteBufMessageBuffer(ByteBufCodec codec, ByteBuf buffer) implements MessageBuffer.Wrapped<ByteBuf> {
    @Override
    public <T> T read(DataType<T> type) {
        return type.read(codec, this);
    }

    @Override
    public <T> void write(DataType<T> type, T value) {
        type.write(codec, this, value);
    }

    @Override
    public byte[] serialize() {
        return ByteBufUtil.getBytes(buffer);
    }

    @Override
    public int length() {
        return buffer.readableBytes();
    }
}
