package dse.server;

import dse.storage.SearchIndex;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Starts one process: a node with an index, or a coordinator in front of several nodes. */
public final class Main {
    private static final String USAGE = """
            node        --data DIR [--port 8080] [--host 127.0.0.1]
            coordinator --shards URL,URL,... [--port 8080] [--host 127.0.0.1] [--timeout-ms 1000]
            """;

    private Main() {}

    public static void main(String[] args) throws IOException {
        // Without this, small replies on reused connections can wait about 40 ms for a TCP ACK.
        System.setProperty("sun.net.httpserver.nodelay", "true");
        try {
            run(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage() + "\n\n" + USAGE);
            System.exit(2);
        }
    }

    private static void run(String[] args) throws IOException {
        if (args.length % 2 == 0) throw new IllegalArgumentException("expected a mode and --name value pairs");
        Map<String, String> options = new HashMap<>();
        for (int i = 1; i < args.length; i += 2) options.put(args[i], args[i + 1]);
        InetSocketAddress address = new InetSocketAddress(options.getOrDefault("--host", "127.0.0.1"),
                Integer.parseInt(options.getOrDefault("--port", "8080")));

        switch (args[0]) {
            case "node" -> {
                SearchIndex index = SearchIndex.open(Path.of(required(options, "--data")), SearchIndex.Options.DEFAULT);
                HttpApi api = HttpApi.forShard(index, address);
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    api.close();
                    try {
                        index.close();
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                }));
                api.start();
            }
            case "coordinator" -> {
                Duration timeout = Duration.ofMillis(Long.parseLong(options.getOrDefault("--timeout-ms", "1000")));
                List<String> shards = List.of(required(options, "--shards").split(","));
                new HttpApi(new Coordinator(shards, timeout), address).start();
            }
            default -> throw new IllegalArgumentException("unknown mode: " + args[0]);
        }
        System.out.println(args[0] + " listening on http://" + address.getHostString() + ":" + address.getPort());
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null) throw new IllegalArgumentException("missing option: " + name);
        return value;
    }
}
