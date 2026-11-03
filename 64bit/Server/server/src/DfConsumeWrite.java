/*
 * [security pass 2 2026-11-01, SEC-07, Research/Notes/SECURITY_FIXES_2026-11-01_part2.md] Persistence worker for the gui override
 * (SFPersistenceWorkerLoadOneCharacter): ONE storage request that deletes the consumed pending records (REIMBURSED rewards, remote
 * bank / backpack items) and writes the character they were merged into.
 *
 * The game wrote the merged character (bqs, one 513 ckf PUT) and only after its reply deleted the pending records (ajd, a second
 * 513 ckf DELETE). A stop / failure between the two commits kept both: the next load merged the same rewards again (duplicate).
 * Here both go into one ckf: the deletes first, then the write. The DbGate (dfhost.dbgate.DbGateHost) applies a request that mixes
 * writes and deletes ALL-OR-NOTHING (any failed op undoes the whole batch, one journal commit), and its journal replay keeps
 * whole records in order, so a torn tail can only lose the trailing write (rewards not granted, never granted twice).
 *
 * The reply (514 gks) comes back to this worker by its own context number; etv's own maps never see it. Result codes: write 0 = ok;
 * delete 0 = deleted, 2 = already gone (both fine, as ajd).
 */
import java.util.Collection;
import spenefett.gamelogic.framework.clientcontrol.persist.SFPersistenceWorkerType;
import spenefett.middlewaremessage.SFMiddlewareMessage;
import spenefett.util.SFGUID;

public class DfConsumeWrite
extends etv {
    private static final int CONTEXT = 0x5EC07000;
    private dox object;
    private SFGUID guid;
    private SFGUID[] deletes;
    private boolean waiting;
    static long requests, failures;

    public DfConsumeWrite() {
        super(SFPersistenceWorkerType.WRITE_SINGLE_OBJECT);
    }

    public void set(dox d, SFGUID g, Collection deleteGuids) {
        if (this.bTA()) {
            dkh.c(5, "DfConsumeWrite", "set: can't set the object while working");
            return;
        }
        this.object = d;
        this.guid = g;
        this.deletes = deleteGuids == null ? new SFGUID[0] : (SFGUID[]) deleteGuids.toArray(new SFGUID[deleteGuids.size()]);
    }

    @Override
    protected void x() {
        this.waiting = false;
    }

    @Override
    protected void y() {
        if (this.guid == null || this.object == null) {
            this.pI("object or GUID is null");
            return;
        }
        bro[] ops = new bro[this.deletes.length + 1];
        for (int i = 0; i < this.deletes.length; i++) {
            ops[i] = new bro();
            ops[i].iY(3);
            ops[i].c(this.deletes[i]);
        }
        bro w = new bro();
        w.iY(2);
        w.c(this.guid);
        w.a(this.object);
        ops[this.deletes.length] = w;
        ckf q = (ckf) this.MessageDelegator.b(513, this.getGUID(), bvd.cUy);
        q.setContext(CONTEXT);
        q.ey(true);
        q.a(ops);
        this.waiting = true;
        requests++;
        this.MessageDelegator.b(q);
    }

    @Override
    public void receiveMiddlewareMessage(SFMiddlewareMessage m) {
        if (m.getMessageType() == 514 && this.waiting && ((gks) m).getContext() == CONTEXT) {
            this.waiting = false;
            isq[] r = ((gks) m).bfl();
            String err = null;
            if (r == null || r.length != this.deletes.length + 1) {
                err = "unexpected number of results " + (r == null ? "null" : String.valueOf(r.length)) + ", expected " + (this.deletes.length + 1);
            } else {
                for (int i = 0; i < r.length && err == null; i++) {
                    int c = r[i].getResult();
                    boolean del = i < this.deletes.length;
                    if (c == 0 || (del && c == 2)) continue;
                    err = (del ? "delete of " : "write of ") + r[i].aj() + " failed: " + c;
                }
            }
            if (err != null) {
                failures++;
                dkh.c(5, "DfConsumeWrite", "[sec07] character " + this.guid + " with " + this.deletes.length + " consumed record(s) NOT stored: " + err);
            }
            this.pI(err);
            return;
        }
        super.receiveMiddlewareMessage(m);
    }
}
