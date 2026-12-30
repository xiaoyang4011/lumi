package home.tvprobe;

public final class RemoteKeyGateTest {
    public static void main(String[] args) {
        String name="SONY TV VRC 001";
        int scan=217,vendor=0x054c,product=0x0eae;
        assert RemoteKeyGate.matches(scan,false,name,vendor,product);
        assert !RemoteKeyGate.matches(scan,true,name,vendor,product);
        assert !RemoteKeyGate.matches(scan,false,"Keyboard",vendor,product);
        assert !RemoteKeyGate.matches(scan,false,name,0,product);
        assert !RemoteKeyGate.matches(scan,false,name,vendor,0);
        for (int n=0;n<768;n++)
            if (n!=scan) assert !RemoteKeyGate.matches(n,false,name,vendor,product);
        RemoteKeyGate filter=new RemoteKeyGate();
        int[] calls={0};
        RemoteKeyGate.Request show=()->{calls[0]++;return true;};
        assert !filter.up(3,10);
        assert !filter.down(3,15,1,show);
        assert filter.down(3,20,0,show);
        assert filter.down(3,20,0,show);
        assert filter.down(3,20,8,show);
        assert !filter.up(4,20);
        assert !filter.up(3,10);
        assert filter.up(3,20);
        assert !filter.up(3,20);
        assert calls[0]==1;
        assert !filter.down(3,40,0,()->false);
        assert !filter.down(3,40,1,show);
        assert !filter.up(3,40);
        assert filter.down(3,50,0,show);
        assert filter.down(3,60,0,show);
        assert !filter.up(3,50);
        assert filter.up(3,60);
        assert filter.down(3,70,0,show);
        filter.clear();
        assert !filter.up(3,70);
        assert calls[0]==4;
        // Opening the page removes the card during DOWN. Its repeats and UP
        // must not select a button in the new page or the app underneath.
        RemoteKeyGate center=new RemoteKeyGate();
        boolean[] visible={true};
        int[] opens={0};
        RemoteKeyGate.Request enter=()->{
            if (!visible[0]) return false;
            visible[0]=false;
            opens[0]++;
            return true;
        };
        assert filter.down(3,100,0,show);
        assert center.down(3,110,0,enter);
        assert center.down(3,110,1,enter);
        assert !center.up(4,110);
        assert center.up(3,110);
        assert filter.up(3,100);
        assert !center.down(3,120,0,enter);
        visible[0]=true;
        assert !center.down(3,120,1,enter);
        assert !center.up(3,120);
        assert opens[0]==1;
        System.out.println("RemoteKeyGate OK");
    }
}
