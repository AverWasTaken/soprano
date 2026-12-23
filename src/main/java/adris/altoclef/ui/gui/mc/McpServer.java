package adris.altoclef.ui.gui.mc;

import com.google.gson.JsonObject;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

// One listener per click, using the HTTP codec already shipped with Minecraft. The URL is the
// credential. Never pass a request, URI or transport exception to a logger or the game chat.
final class McpServer implements AutoCloseable {
    interface Handler {
        Map<String, ?> call(String name, JsonObject args, BooleanSupplier connected) throws InterruptedException;
    }

    private final MultiThreadIoEventLoopGroup io = new MultiThreadIoEventLoopGroup(1,
            Thread.ofPlatform().name("Soprano MCP network").daemon().factory(), NioIoHandler.newFactory());
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(0, 6, 15, TimeUnit.SECONDS,
            new SynchronousQueue<>(), Thread.ofPlatform().name("Soprano MCP request ", 1).daemon().factory());
    private final Handler handler;
    private final String path;
    private final Channel listener;
    private int connections; // only touched by the single network loop

    McpServer(Handler handler) {
        this.handler = handler;
        try {
            byte[] secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            path = "/mcp/" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
            listener = new ServerBootstrap().group(io).channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 16)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel channel) {
                            if (!channel.remoteAddress().getAddress().isLoopbackAddress() || connections >= 16) {
                                channel.close();
                                return;
                            }
                            connections++;
                            var deadline = channel.eventLoop().schedule((Runnable) channel::close, 32, TimeUnit.SECONDS);
                            channel.closeFuture().addListener(f -> {
                                deadline.cancel(false);
                                connections--;
                            });
                            channel.pipeline().addLast(new HttpServerCodec(), new HttpObjectAggregator(16 * 1024, true), new Request());
                        }
                    }).bind(new InetSocketAddress("127.0.0.1", 0)).syncUninterruptibly().channel();
        } catch (Throwable failure) {
            shutdown();
            throw new IllegalStateException("Could not open the local listener.");
        }
    }

    String endpoint() {
        return "http://127.0.0.1:" + ((InetSocketAddress) listener.localAddress()).getPort() + path;
    }

    // Never accept a browser origin, even on localhost. Do not resolve the supplied host or decode
    // the path. A query, fragment, different authority or second Host must fail closed.
    static int check(FullHttpRequest request, int port, String path) {
        HttpHeaders headers = request.headers();
        if (!request.decoderResult().isSuccess()) return 400;
        if (headers.contains(HttpHeaderNames.ORIGIN) || headers.contains("Sec-Fetch-Site")
                || headers.getAll(HttpHeaderNames.HOST).size() != 1
                || !("127.0.0.1:" + port).equals(headers.get(HttpHeaderNames.HOST))) return 403;
        if (!MessageDigest.isEqual(path.getBytes(StandardCharsets.UTF_8), request.uri().getBytes(StandardCharsets.UTF_8))) return 404;
        if (!HttpMethod.POST.equals(request.method())) return 405;
        String type = headers.get(HttpHeaderNames.CONTENT_TYPE);
        if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json")
                || headers.contains(HttpHeaderNames.CONTENT_ENCODING)) return 415;
        return 200;
    }

    private final class Request extends SimpleChannelInboundHandler<FullHttpRequest> {
        private boolean received;

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
            if (received) {
                ctx.close();
                return;
            }
            received = true;
            int status = check(request, ((InetSocketAddress) ctx.channel().localAddress()).getPort(), path);
            if (status != 200) {
                send(ctx, status, "");
                return;
            }
            String body = request.content().toString(StandardCharsets.UTF_8);
            HttpHeaders h = request.headers();
            var headers = new McpProtocol.Headers(h.get("MCP-Protocol-Version"), h.get("Mcp-Method"), h.get("Mcp-Name"));
            try {
                var work = workers.submit(() -> {
                    try {
                        var reply = McpProtocol.handle(body, headers,
                                (name, args) -> handler.call(name, args, ctx.channel()::isActive));
                        if (!workers.isShutdown()) send(ctx, reply.status(), reply.body());
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        ctx.close();
                    } catch (RuntimeException ex) {
                        send(ctx, 500, "");
                    }
                });
                ctx.channel().closeFuture().addListener(f -> work.cancel(true));
            } catch (RejectedExecutionException busy) {
                send(ctx, 503, "");
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            ctx.close();
        }
    }

    private static void send(ChannelHandlerContext ctx, int status, String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        var response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(status),
                Unpooled.wrappedBuffer(bytes));
        response.headers().set(HttpHeaderNames.CONNECTION, "close").set(HttpHeaderNames.CACHE_CONTROL, "no-store")
                .setInt(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        if (bytes.length > 0) response.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json");
        if (status == 405) response.headers().set(HttpHeaderNames.ALLOW, "POST");
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    @Override
    public void close() {
        listener.close();
        shutdown();
    }

    private void shutdown() {
        workers.shutdownNow();
        io.shutdownGracefully(0, 1, TimeUnit.SECONDS);
    }
}
