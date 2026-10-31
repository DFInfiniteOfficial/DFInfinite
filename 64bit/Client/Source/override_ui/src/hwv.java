/*
 * Decompiled with CFR 0.152.
 */
import java.util.Set;
import spenefett.gamelogic.framework.clientcontrol.SFPlayerAccessLevelType;
import spenefett.gamelogic.framework.object.chat.SFChatConstants$ChatNotificationType;
import spenefett.gamelogic.message.SFMessageBase;
import spenefett.gamelogic.message.chat.SFChatCommandParameter$TYPE;
import spenefett.util.SFGUID;
import spenefett.util.SFVector3;

public class hwv
extends cz {
    private static final int iDB = 10000;
    private static final hbe iDC = new lns("null");
    protected static final gxe eoY = gxe.hMg;
    private static final ezp[] eH = new ezp[0];
    private Set iDD = kvs.cgK();
    public static final ahr iDE = new ahr(hwv.class, cz.eI, "ChatProxy", eH, null);
    protected static final aan[] iDF = new aan[0];
    private final aps iDG = new kwc(this);
    private final aps fDW = new kwf(this);
    private final sf fDU = new kvz(this);
    private final clb iDH = new clb();
    protected final kki fq;
    private boolean Initialized;

    public hwv(ahr ahr2) {
        super(ahr2);
        this.fq = new kki(this.iDH.dIH, this.fDU, this.fDW);
    }

    @Override
    public void receiveMessage(SFMessageBase sFMessageBase) {
        assert (this.Initialized);
        assert (sFMessageBase.alC().equals(this.getGUID()));
        if (this.iDH.G(sFMessageBase)) {
            return;
        }
        assert (false) : sFMessageBase;
    }

    @Override
    protected void A() {
        this.Initialized = true;
        super.A();
        this.aD(true);
        this.Initialized = true;
    }

    @Override
    protected void B() {
        assert (this.Initialized);
        this.aD(false);
        super.B();
        this.Initialized = false;
    }

    protected void a(int n2, Object[] objectArray, String string) {
        assert (this.Initialized);
        assert (kax.bz(objectArray));
        assert (false) : n2;
    }

    private void c(int n2, Object[] objectArray) {
        switch (objectArray.length) {
            case 0: {
                this.Bh(n2);
                break;
            }
            case 1: {
                this.f(n2, objectArray[0]);
                break;
            }
            default: {
                assert (false);
                break;
            }
        }
    }

    private void Bh(int n2) {
        Object object = this.C(n2);
        ezp ezp2 = this.bz().dM(n2);
        hbe hbe2 = object == null ? iDC : ezp2.A(object);
        this.l(eab.eWd.a(new lns(ezp2.getPropertyName()), hbe2));
    }

    private void f(int n2, Object object) {
        ezp ezp2 = this.bz().dM(n2);
        Object object2 = object;
        Class clazz = ezp2.aLe();
        if (clazz == SFVector3.class) {
            object2 = SFVector3.fromString((String)object);
        } else if (clazz == jei.class) {
            object2 = jei.pp((String)object);
        }
        int n3 = ezp2.W(object2);
        if (n3 != 0) {
            hbe hbe2 = eab.eRf;
            if (ezp2 instanceof hup) {
                hup hup2 = (hup)ezp2;
                hbe hbe3 = hup2.A(object);
                switch (n3) {
                    case 3: {
                        hbe hbe4 = hup2.A(hup2.bxu());
                        hbe2 = eab.eWo.a(hbe3, hbe4);
                        break;
                    }
                    case 4: {
                        hbe hbe5 = hup2.A(hup2.bxu());
                        hbe2 = eab.eWp.a(hbe3, hbe5);
                        break;
                    }
                }
            }
            this.m(hbe2);
            return;
        }
        this.a(n2, object2);
    }

    protected final void a(SFPlayerAccessLevelType sFPlayerAccessLevelType, int n2, String string, hbe hbe2, aan[] aanArray) {
        if (hip.acL.ordinal() >= DfCommandLevels.effective(string, sFPlayerAccessLevelType.ordinal())) {   // command permission table (notes/chat_commands.md): the owner's tiers override the game's level per command
            this.a(true, n2, string, hbe2, aanArray);
            this.iDD.add(n2);
        }
    }

    protected final void byv() {
        for (Integer n2 : (Iterable<Integer>)this.iDD) {
            this.a(false, (int)n2, null, null, null);
        }
        this.iDD.clear();
    }

    private final void a(boolean bl2, int n2, String string, hbe hbe2, aan[] aanArray) {
        if (bl2) {
            assert (string != null);
            assert (hbe2 != null);
            assert (aanArray != null);
            fvg fvg2 = (fvg)this.n(2306, bvd.cXN);
            fvg2.fDp = n2;
            fvg2.gUW = string;
            fvg2.gUX = hbe2;
            fvg2.gUY = aanArray;
            this.a(fvg2);
        } else {
            hyq hyq2 = (hyq)this.n(2307, bvd.cXN);
            hyq2.fDp = n2;
            this.a(hyq2);
        }
    }

    protected final void l(hbe hbe2) {
        heu heu2 = (heu)this.MessageDelegator.a(2305, this.getGUID(), bvd.cXO);
        heu2.a(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC);
        heu2.aKO = new hbe[]{hbe2};
        this.MessageDelegator.w(heu2);
    }

    protected final void m(hbe hbe2) {
        heu heu2 = (heu)this.MessageDelegator.a(2305, this.getGUID(), bvd.cXO);
        heu2.a(SFChatConstants$ChatNotificationType.NOTIFICATION_GENERIC_ERROR);
        heu2.aKO = new hbe[]{hbe2};
        this.MessageDelegator.w(heu2);
    }

    protected final SFMessageBase n(int n2, SFGUID sFGUID) {
        SFMessageBase sFMessageBase = this.MessageDelegator.a(n2, this.GUID, sFGUID);
        assert (sFMessageBase != null);
        assert (sFMessageBase.caC() == 0 || sFMessageBase.caC() == n2);
        return sFMessageBase;
    }

    protected final void a(SFMessageBase sFMessageBase) {
        assert (this.Initialized);
        assert (sFMessageBase.cC() == this.GUID);
        assert (sFMessageBase.alC() != null);
        this.MessageDelegator.d(sFMessageBase);
    }

    protected final void a(SFGUID sFGUID, SFMessageBase sFMessageBase) {
        assert (this.Initialized);
        assert (sFGUID != null);
        assert (sFMessageBase != null);
        bc bc2 = (bc)this.MessageDelegator.a(11078, this.GUID, sFGUID);
        bc2.bJ = sFMessageBase;
        this.MessageDelegator.d(bc2);
    }

    protected final jad uk(int n2) {
        jad jad2 = this.MessageDelegator.ef(n2);
        assert (jad2 != null);
        assert (jad2.getRequestType() == n2) : jad2.getRequestType();
        jad2.i(this.GUID);
        return jad2;
    }

    protected final void a(jad jad2) {
        assert (this.Initialized);
        assert (jad2.GC() == this.GUID) : jad2.GC();
        this.MessageDelegator.a(jad2);
    }

    protected final void f(ayp ayp2) {
        assert (this.Initialized);
        this.MessageDelegator.a(ayp2);
    }

    private SFChatCommandParameter$TYPE c(Class clazz) {
        if (clazz == hnz.class) {
            return SFChatCommandParameter$TYPE.BOOLEAN;
        }
        if (clazz == lth.class) {
            return SFChatCommandParameter$TYPE.INTEGER;
        }
        if (clazz == koz.class) {
            return SFChatCommandParameter$TYPE.FLOAT;
        }
        if (clazz == hkv.class) {
            return SFChatCommandParameter$TYPE.DOUBLE;
        }
        if (clazz == String.class) {
            return SFChatCommandParameter$TYPE.STRING;
        }
        return SFChatCommandParameter$TYPE.STRING;
    }

    protected final void a(SFChatConstants$ChatNotificationType sFChatConstants$ChatNotificationType, hbe ... hbeArray) {
        heu heu2 = (heu)this.MessageDelegator.a(2305, this.GUID, bvd.cXO);
        heu2.a(sFChatConstants$ChatNotificationType);
        heu2.aKO = hbeArray;
        this.MessageDelegator.w(heu2);
    }

    private void lE(boolean bl2) {
        if (!bl2) {
            return;
        }
        ahr ahr2 = this.bz();
        int n2 = ahr2.getPropertyCount();
        for (int i2 = 0; i2 < n2; ++i2) {
            ezp ezp2 = ahr2.dM(i2);
            if (hip.acL.ordinal() < ezp2.fSY.ordinal()) continue;
            int n3 = 10000 + i2;
            String string = null;
            hbe hbe2 = null;
            aan[] aanArray = null;
            if (bl2) {
                string = ezp2.getPropertyName();
                hbe2 = ezp2.aLc();
                assert (hbe2 != null);
                SFChatCommandParameter$TYPE sFChatCommandParameter$TYPE = this.c(ezp2.aLe());
                hbe hbe3 = null;
                if (ezp2 instanceof hup) {
                    hup hup2 = (hup)ezp2;
                    hbe3 = eab.eWm.a(ezp2.A(ezp2.getDefaultValue()), ezp2.A(hup2.bxu()), ezp2.A(hup2.bxv()));
                } else {
                    hbe3 = eab.eWn.a(ezp2.A(ezp2.getDefaultValue()));
                }
                aanArray = new aan[]{new aan("value", sFChatCommandParameter$TYPE, true, hbe3)};
            }
            this.a(bl2, n3, string, hbe2, aanArray);
        }
    }

    private void aD(boolean bl2) {
        this.lE(bl2);
        this.fq.dIH.a(bl2, evi.class, this.iDG);
    }

    static /* synthetic */ void a(hwv hwv2, int n2, Object[] objectArray) {
        hwv2.c(n2, objectArray);
    }

    static /* synthetic */ boolean a(hwv hwv2) {
        return hwv2.Initialized;
    }

    static /* synthetic */ SFGUID b(hwv hwv2) {
        return hwv2.GUID;
    }

    static /* synthetic */ SFGUID c(hwv hwv2) {
        return hwv2.GUID;
    }

    static /* synthetic */ SFGUID d(hwv hwv2) {
        return hwv2.GUID;
    }
}

