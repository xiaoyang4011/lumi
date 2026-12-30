package home.tvprobe;

/** Uses a synthetic profile emitted by the same generator as the real catalogue. */
public final class RemoteProfileTest {
    private static final RemoteProfile SONY = RemoteProfile.SONY;
    private static final RemoteProfile DEMO = FixtureRemotes.ALL[0];

    private static RemoteProfile find(RemoteProfile... profiles) {
        return RemoteProfile.find(profiles,"Example","Demo TV",34,false,
                "Demo Voice Remote",4660,22136);
    }

    public static void main(String[] args) {
        assert find() == null;
        assert find(DEMO) == DEMO && find(DEMO, DEMO) == null;
        assert find(SONY, DEMO) == DEMO && find(DEMO, SONY) == DEMO;
        assert DEMO.id.equals("demo-remote");
        assert DEMO.voice(582,231) && !DEMO.voice(582,84) && !DEMO.voice(217,231);
        assert !DEMO.voice(582,23);
        assert !DEMO.allowed(false,"v1","");
        assert DEMO.allowed(true,"v1","");
        assert DEMO.allowed(false,"v1",DEMO.activation("v1"));
        assert !DEMO.allowed(false,"v2",DEMO.activation("v1"));
        assert !DEMO.allowed(false,"v1","stale/v1");
        assert SONY.allowed(false,"any","");
        RemoteProfile[] table = {DEMO};
        for (int i=0;i<7;i++) {
            assert RemoteProfile.find(table, i==0?"Other":"Example", i==1?"Other":"Demo TV",
                    i==2?35:34, i==3, i==4?"Other":"Demo Voice Remote",
                    i==5?123:4660, i==6?999:22136)==null;
        }
        for (RemoteProfile p : BundledRemotes.ALL)
            assert !p.id.startsWith("demo-") && p.route != RemoteProfile.Route.SONY;

        // Even an injected in-memory collision cannot replace or expand the 1.0 Sony path.
        RemoteProfile fake = new RemoteProfile("bad","abc","Example","BRAVIA 4K AE2",34,
                "SONY TV VRC 001",0x054c,0x0eae,582,231,RemoteProfile.Route.REMOTE_MIX);
        for (String model : new String[]{"BRAVIA 4K AE2","Demo TV","Other firmware"}) {
            for (int sdk=31;sdk<=39;sdk++) {
                RemoteProfile[] mixed={fake,DEMO,fake};
                assert RemoteProfile.find(mixed,"Example",model,sdk,false,
                        "SONY TV VRC 001",0x054c,0x0eae)==SONY;
                assert RemoteProfile.find(mixed,"Example",model,sdk,true,
                        "SONY TV VRC 001",0x054c,0x0eae)==null;
            }
        }
        for (int i=0;i<768;i++) assert SONY.voice(i,231)==(i==217);
        assert SONY.voice(217,0) && SONY.voice(217,84);
        assert SONY.route.accepts(true,true,"vendor:mixr:port");
        assert !DEMO.route.accepts(true,true,"vendor:mixr:port");
        assert !DEMO.route.accepts(true,true,"mixr:");
        for (RemoteProfile.Route route : RemoteProfile.Route.values()) {
            assert route.accepts(true,true,"mixr:port");
            assert !route.accepts(false,true,"mixr:port");
            assert !route.accepts(true,false,"mixr:port");
            assert !route.accepts(true,true,null);
            assert !route.accepts(true,true,"built-in");
        }

        RemoteVoiceKey key = new RemoteVoiceKey();
        int[] calls={0};
        RemoteKeyGate.Request show=()->{calls[0]++;return true;};
        assert !key.down(null,4,100,0,582,231,show);
        assert !key.down(DEMO,4,100,0,582,23,show);
        assert key.down(SONY,4,100,0,217,84,show);
        assert !key.down(DEMO,5,200,0,582,231,show);
        assert !key.up(4,100,582,231);
        assert key.up(4,100,217,0);
        assert key.down(DEMO,5,300,0,582,231,show);
        assert key.down(DEMO,5,300,3,582,231,show);
        assert !key.up(4,300,582,231);
        assert !key.up(5,300,582,84);
        assert !key.up(5,310,582,231);
        assert !key.up(5,300,217,231);
        assert key.up(5,300,582,231);
        assert !key.up(5,300,582,231);
        assert !key.down(DEMO,5,400,0,582,231,()->false);
        assert !key.up(5,400,582,231);
        assert key.down(DEMO,5,500,0,582,231,show);
        key.clear();
        assert !key.up(5,500,582,231);
        assert calls[0]==3;

        VoiceButton input=new VoiceButton();
        assert input.open(1);
        // Neither a background card nor an activity that just exited self-check may take this press.
        assert input.edge(1,true,500,505,DEMO,true)==0;
        assert input.claim(550,false)==null;
        VoiceButton.Press check=input.claim(600,true);
        assert check!=null && check.selfCheck && check.profile==DEMO && check.time==500;
        assert input.claim(650,true)==null;
        assert input.edge(1,false,900,901,null,false)==500;
        assert input.edge(1,true,1000,1001,SONY,false)==0;
        assert input.claim(1005,true)==null;
        VoiceButton.Press regular=input.claim(1010,false);
        assert regular!=null && !regular.selfCheck && regular.profile==SONY;
        assert input.edge(1,false,4000,4001,null,false)==1000;
        RemoteProfile trial=RemoteProfile.trial("Example","Trial TV",34,false,"Sample",11,22,550,84,1900);
        assert trial!=null && trial.trialOnly() && !DEMO.trialOnly() && !SONY.trialOnly();
        assert RemoteProfile.possibleVoice(550,84,trial);
        assert !trial.allowed(false,"v1",trial.activation("v1"));
        assert trial.allowed(true,"v1","");
        assert RemoteProfile.trial("Example","Trial TV",34,true,"Sample",11,22,550,84,1900)==null;
        assert RemoteProfile.trial("Example","Trial TV",34,false,"Sample",11,22,550,4,1900)==null;
        assert RemoteProfile.trial("Example","Trial TV",34,false,"Sample",11,22,550,84,40)==null;
        assert RemoteProfile.trial("Example","BRAVIA 4K AE2",34,false,"Sample",11,22,550,84,1900)==null;
        assert RemoteProfile.trial("Sony","TV",34,false,"SONY TV VRC 001",0x054c,0x0eae,217,84,1500)==null;
        assert input.edge(1,true,5000,5001,trial,false)==0 && input.claim(5005,false)==null;
        assert input.edge(1,true,6000,6001,trial,true)==0 && input.claim(6100,false)==null;
        assert input.claim(6200,true).profile==trial;
        assert input.edge(1,false,7600,7601,null,false)==6000;
        System.out.println("Hardware identity, firmware consent, key ownership and routes OK");
    }
}
