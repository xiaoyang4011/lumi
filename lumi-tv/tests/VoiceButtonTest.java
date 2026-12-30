package home.tvprobe;

/** Pure Java. Run with -ea. */
public final class VoiceButtonTest {
    public static void main(String[] args) {
        VoiceButton button=new VoiceButton();
        assert !button.ready() && button.claim(100)==0;
        assert button.open(1);
        assert button.ready() && button.claim(200)==0;
        // No assistant invocation during this short tap.
        assert button.edge(1,true,280,282)==0;
        assert button.edge(1,false,320,324)==0;
        assert button.claim(360)==0;
        // A long hold with a duplicate press, a stale UP, and a repeated release.
        assert button.edge(1,true,500,510)==0;
        assert button.claim(905)==500;
        assert button.claim(910)==0;
        assert button.edge(1,true,500,920)==0;
        assert button.edge(1,false,460,950)==0;
        assert button.edge(1,false,11200,11206)==500;
        assert button.edge(1,false,11200,11209)==0;
        // A second real press without UP cancels the first press.
        assert button.edge(1,true,12000,12005)==0;
        assert button.claim(12410)==12000;
        assert button.edge(1,true,13100,13105)==-12000;
        assert button.claim(13500)==13100;
        // Broken connection, old channel and unreasonably late timestamps.
        assert button.close(1);
        assert !button.ready() && button.edge(1,false,13600,13605)==0;
        assert button.open(2) && !button.open(1) && !button.close(1);
        assert button.edge(1,true,15000,15000)==0;
        assert button.claim(15100)==0;
        assert button.edge(2,true,15000,17000)==0;
        assert button.claim(17500)==0;
        assert button.edge(2,true,18000,18001)==0;
        assert button.claim(23000)==0;
        System.out.println("VoiceButton OK");
    }
}
