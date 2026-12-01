/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import org.geoserver.acl.authorization.AccessRequest;

/**
 * The authorization requests of the in-process benchmarks, for the deployment sizes of the REST benchmark: the
 * same naming of roles, users and layers, and the same rules for the roles of a user. The sequence of requests
 * differs from the one of k6.
 */
public final class RequestKeys {

    /** The deployment sizes of the benchmarks, with the geometry profile of each. */
    public enum Size {
        SMALL(5, 2, 5, 200, "100m"),
        LARGE(20, 10, 5, 2000, "full");

        private final int roles;
        private final int workspaces;
        private final int layersPerWorkspace;
        private final int users;
        private final String profile;

        Size(int roles, int workspaces, int layersPerWorkspace, int users, String profile) {
            this.roles = roles;
            this.workspaces = workspaces;
            this.layersPerWorkspace = layersPerWorkspace;
            this.users = users;
            this.profile = profile;
        }

        public String profile() {
            return profile;
        }
    }

    private record User(String name, Set<String> roles, String sourceAddress) {}

    private record Layer(String workspace, String name) {}

    private record ServicePair(String service, String request) {}

    private static final List<ServicePair> SERVICE_PAIRS = List.of(
            new ServicePair("WMS", "GetMap"),
            new ServicePair("WMS", "GetFeatureInfo"),
            new ServicePair("WFS", "GetFeature"));
    private static final String FIRST_STATE = "bayern";
    private static final double ONE_ROLE_SHARE = 0.5;
    private static final double TWO_ROLES_SHARE = 0.35;
    private static final int ADDRESSES_PER_SUBNET = 250;
    private static final long GOLDEN_GAMMA = 0x9E3779B97F4A7C15L;

    private final long seed;
    private final List<User> users;
    private final List<Layer> layers;
    private final Map<String, String> stateByRole;
    private final double[] userCdf;
    private final double[] layerCdf;

    private RequestKeys(
            long seed, List<User> users, List<Layer> layers, Map<String, String> stateByRole, double zipfS) {
        this.seed = seed;
        this.users = users;
        this.layers = layers;
        this.stateByRole = stateByRole;
        this.userCdf = zipfCdf(users.size(), zipfS);
        this.layerCdf = zipfCdf(layers.size(), zipfS);
    }

    public static RequestKeys generate(Size size, long seed, double zipfS) {
        Manifest manifest = Manifest.read(StateGeometries.defaultManifest());
        SplittableRandom random = new SplittableRandom(seed);
        Map<String, String> stateByRole = assignStates(size.roles, breadthFirstStates(manifest));
        List<User> users = generateUsers(size.users, stateByRole, manifest, random);
        return new RequestKeys(seed, users, layersOf(size), stateByRole, zipfS);
    }

    /**
     * Request number index of a run, with Zipf popularity over users and layers. The same index gives the same
     * request in each run and on each thread.
     */
    public AccessRequest accessRequestAt(int index) {
        SplittableRandom random = new SplittableRandom(seed * GOLDEN_GAMMA + index);
        User user = users.get(zipfIndex(userCdf, random.nextDouble()));
        Layer layer = layers.get(zipfIndex(layerCdf, random.nextDouble()));
        ServicePair pair = SERVICE_PAIRS.get(random.nextInt(SERVICE_PAIRS.size()));
        return accessRequest(user, layer, pair);
    }

    /**
     * Distinct requests: the users in order on each layer with WMS GetMap, as the cold keys of the REST
     * benchmark, then with the other service pairs.
     */
    public List<AccessRequest> distinctAccessRequests(int count) {
        int available = distinctCount();
        if (count > available) {
            throw new IllegalArgumentException("at most " + available + " distinct requests, asked for " + count);
        }
        List<AccessRequest> requests = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            requests.add(distinctAccessRequestAt(index));
        }
        return requests;
    }

    /** The number of distinct requests: users times layers times service pairs. */
    public int distinctCount() {
        return SERVICE_PAIRS.size() * users.size() * layers.size();
    }

    /** The state limiting a role. */
    public String rolesState(String role) {
        return stateByRole.get(role);
    }

    private AccessRequest distinctAccessRequestAt(int index) {
        int layer = index % layers.size();
        int user = (index / layers.size()) % users.size();
        int pair = index / (layers.size() * users.size());
        return accessRequest(users.get(user), layers.get(layer), SERVICE_PAIRS.get(pair));
    }

    private static AccessRequest accessRequest(User user, Layer layer, ServicePair pair) {
        return AccessRequest.builder()
                .user(user.name())
                .roles(user.roles())
                .sourceAddress(user.sourceAddress())
                .service(pair.service())
                .request(pair.request())
                .workspace(layer.workspace())
                .layer(layer.name())
                .build();
    }

    /** The states in breadth-first order from Bayern: consecutive roles get neighboring states. */
    private static List<String> breadthFirstStates(Manifest manifest) {
        List<String> order = new ArrayList<>(List.of(FIRST_STATE));
        Set<String> visited = new HashSet<>(order);
        Deque<String> queue = new ArrayDeque<>(order);
        while (!queue.isEmpty()) {
            List<String> neighbors =
                    new ArrayList<>(manifest.state(queue.poll()).neighbors());
            neighbors.sort(null);
            for (String neighbor : neighbors) {
                if (visited.add(neighbor)) {
                    order.add(neighbor);
                    queue.add(neighbor);
                }
            }
        }
        manifest.states().stream()
                .map(Manifest.State::slug)
                .filter(slug -> !visited.contains(slug))
                .sorted()
                .forEach(order::add);
        return order;
    }

    private static Map<String, String> assignStates(int roles, List<String> states) {
        Map<String, String> stateByRole = new LinkedHashMap<>();
        for (int index = 0; index < roles; index++) {
            stateByRole.put("ROLE_R%02d".formatted(index + 1), states.get(index % states.size()));
        }
        return stateByRole;
    }

    private static List<User> generateUsers(
            int count, Map<String, String> stateByRole, Manifest manifest, SplittableRandom random) {
        int[] roleCounts = shuffle(roleCountsOf(count), random);
        List<User> users = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            Set<String> roles = pickRoles(roleCounts[index], stateByRole, manifest, random);
            users.add(new User("u%04d".formatted(index + 1), roles, sourceAddress(index)));
        }
        return users;
    }

    /**
     * Half of the users have one role, 35% two and the rest three. The counts are shuffled: the most popular
     * users then have as many roles as the others.
     */
    private static int[] roleCountsOf(int users) {
        int oneRole = (int) Math.round(users * ONE_ROLE_SHARE);
        int twoRoles = (int) Math.round(users * TWO_ROLES_SHARE);
        int[] counts = new int[users];
        Arrays.fill(counts, 0, oneRole, 1);
        Arrays.fill(counts, oneRole, oneRole + twoRoles, 2);
        Arrays.fill(counts, oneRole + twoRoles, users, 3);
        return counts;
    }

    private static int[] shuffle(int[] values, SplittableRandom random) {
        int[] shuffled = values.clone();
        for (int index = shuffled.length - 1; index > 0; index--) {
            int other = random.nextInt(index + 1);
            int value = shuffled[index];
            shuffled[index] = shuffled[other];
            shuffled[other] = value;
        }
        return shuffled;
    }

    /**
     * The first role is picked among all roles. The extra roles are picked among the roles of neighboring states,
     * and among the other roles once none is left.
     */
    private static Set<String> pickRoles(
            int count, Map<String, String> stateByRole, Manifest manifest, SplittableRandom random) {
        List<String> roles = new ArrayList<>(stateByRole.keySet());
        String first = roles.get(random.nextInt(roles.size()));
        Set<String> neighborStates =
                Set.copyOf(manifest.state(stateByRole.get(first)).neighbors());
        Set<String> picked = new LinkedHashSet<>(List.of(first));
        while (picked.size() < count) {
            List<String> unused =
                    roles.stream().filter(role -> !picked.contains(role)).toList();
            List<String> neighborRoles = unused.stream()
                    .filter(role -> neighborStates.contains(stateByRole.get(role)))
                    .toList();
            List<String> candidates = neighborRoles.isEmpty() ? unused : neighborRoles;
            picked.add(candidates.get(random.nextInt(candidates.size())));
        }
        return picked;
    }

    private static String sourceAddress(int userIndex) {
        int subnet = userIndex / ADDRESSES_PER_SUBNET;
        int host = userIndex % ADDRESSES_PER_SUBNET + 1;
        return "10.0." + subnet + "." + host;
    }

    private static List<Layer> layersOf(Size size) {
        List<Layer> layers = new ArrayList<>();
        for (int workspace = 1; workspace <= size.workspaces; workspace++) {
            for (int layer = 1; layer <= size.layersPerWorkspace; layer++) {
                layers.add(new Layer("ws%02d".formatted(workspace), "l" + layer));
            }
        }
        return layers;
    }

    /** The cumulative probabilities of ranks 0 to n - 1 under Zipf, with weight 1 / (rank + 1)^s. */
    private static double[] zipfCdf(int n, double s) {
        double[] cdf = new double[n];
        double total = 0;
        for (int rank = 0; rank < n; rank++) {
            total += 1 / Math.pow(rank + 1, s);
            cdf[rank] = total;
        }
        for (int rank = 0; rank < n; rank++) {
            cdf[rank] /= total;
        }
        cdf[n - 1] = 1;
        return cdf;
    }

    /** The first rank whose cumulative probability exceeds u. */
    private static int zipfIndex(double[] cdf, double u) {
        int found = Arrays.binarySearch(cdf, u);
        int rank = found >= 0 ? found + 1 : -found - 1;
        return Math.min(rank, cdf.length - 1);
    }
}
