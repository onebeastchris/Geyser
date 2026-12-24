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

package org.geysermc.geyser.event.type;

import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.network.channel.GeyserChannel;
import org.geysermc.geyser.network.channel.MessageFormat;
import org.geysermc.geyser.network.channel.RegistrationBuilder;
import org.geysermc.geyser.session.GeyserSession;

public class SessionDefineNetworkChannelsEventImpl extends SessionDefineNetworkChannelsEvent {
    private final GeyserSession session;

    public SessionDefineNetworkChannelsEventImpl(GeyserSession session, State state) {
        super(session, state);
        this.session = session;
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"}) // The factory takes any buffer, so also the one of the default codec
    public <M extends Message<MessageBuffer>> Builder.Initial<M> define(NetworkChannel channel, MessageFactory<MessageBuffer, M> messageFactory) {
        return define(channel, (MessageCodec) ((GeyserChannel) channel).defaultCodec(), messageFactory);
    }

    @Override
    public <P> Builder.Initial<Message.PacketWrapped<MessageBuffer, P>> define(PacketChannel<P> channel) {
        return new RegistrationBuilder<>(session.network(), (GeyserChannel) channel, null);
    }

    @Override
    public <T extends MessageBuffer, M extends Message<T>> Builder.Initial<M> define(NetworkChannel channel, MessageCodec<T> codec, MessageFactory<T, M> messageFactory) {
        return new RegistrationBuilder<>(session.network(), (GeyserChannel) channel, new MessageFormat<>(codec, messageFactory));
    }
}
