package dfhost.frontend;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The native MulticastManager's group table, fed by 281 htd at {@code (G,1800,6)} (GL jnw, jnw.java:118-205):
 * {@code gdp} 0 create the group with the members in {@code aCu}, 1 delete it, 2 add members, 3 remove members
 * (htd constants hrs/hrt/iza/izb). The group GUID {@code izc} comes from jnw.bSJ():
 * {@code 0xFFF9000000000000 | node<<38 | counter}, so every group lives on pseudo-node 65529 and carries the
 * creating GL's node id. Members are the destination GUIDs the single-subscriber path of jnw would use directly
 * (the client-side copy of the state object, or the subscriber GUID): a record sent to the group is delivered as
 * one copy per member with the destination replaced by the member GUID. See
 * notes/frontend_services_impl.md section 3.
 */
final class MulticastGroups {

    static final int OP_CREATE = 0, OP_DELETE = 1, OP_ADD = 2, OP_REMOVE = 3;
    /** Pseudo-node of every multicast group GUID (bvd.cSq). */
    static final int GROUP_NODE = 65529;

    static final class Group {
        final long guid;
        final int ownerNode;
        final Set<Long> members = new LinkedHashSet<Long>();
        volatile long messages, copies;

        Group(long guid, int ownerNode) {
            this.guid = guid;
            this.ownerNode = ownerNode;
        }
    }

    private final Map<Long, Group> groups = new ConcurrentHashMap<Long, Group>();
    final AtomicLong ops = new AtomicLong(), messages = new AtomicLong(), copies = new AtomicLong();

    static String opName(int op) {
        return op == OP_CREATE ? "create" : op == OP_DELETE ? "delete" : op == OP_ADD ? "add" : op == OP_REMOVE ? "remove"
                : "op" + op;
    }

    /** Applies one 281 htd; returns the group size afterwards (-1 when it no longer exists). */
    int apply(int op, long group, List<Long> members, int fromNode, StringBuilder note) {
        ops.incrementAndGet();
        Group g = groups.get(group);
        switch (op) {
            case OP_CREATE:
                if (g != null) {
                    note.append(" (group existed with ").append(g.members.size()).append(" members; replaced)");
                }
                g = new Group(group, fromNode);
                synchronized (g) {
                    g.members.addAll(members);
                }
                groups.put(group, g);
                return g.members.size();
            case OP_DELETE:
                if (groups.remove(group) == null) {
                    note.append(" (unknown group)");
                }
                return -1;
            case OP_ADD:
                if (g == null) {
                    note.append(" (unknown group: created)");
                    g = new Group(group, fromNode);
                    groups.put(group, g);
                }
                synchronized (g) {
                    g.members.addAll(members);
                    return g.members.size();
                }
            case OP_REMOVE:
                if (g == null) {
                    note.append(" (unknown group)");
                    return -1;
                }
                synchronized (g) {
                    g.members.removeAll(members);
                    return g.members.size();   // jnw deletes the group itself (gdp 1) when its count reaches 0
                }
            default:
                note.append(" (unknown operation; ignored)");
                return g == null ? -1 : g.members.size();
        }
    }

    /** Members of a group (copy), or null if the group is unknown. Counts one message. */
    List<Long> membersForSend(long group) {
        Group g = groups.get(group);
        if (g == null) {
            return null;
        }
        List<Long> l;
        synchronized (g) {
            l = new ArrayList<Long>(g.members);
        }
        g.messages++;
        g.copies += l.size();
        messages.incrementAndGet();
        copies.addAndGet(l.size());
        return l;
    }

    int size(long group) {
        Group g = groups.get(group);
        if (g == null) {
            return -1;
        }
        synchronized (g) {
            return g.members.size();
        }
    }

    /** Removes every member on a client node (its connection closed); returns how many were removed. */
    int removeNode(int node) {
        int n = 0;
        for (Group g : groups.values()) {
            synchronized (g) {
                for (java.util.Iterator<Long> it = g.members.iterator(); it.hasNext();) {
                    if (Guid.node(it.next()) == node) {
                        it.remove();
                        n++;
                    }
                }
            }
        }
        return n;
    }

    int groupCount() {
        return groups.size();
    }

    String report() {
        return groups.size() + " multicast group(s), " + ops.get() + " 281 ops, " + messages.get() + " group messages -> "
                + copies.get() + " copies";
    }
}
