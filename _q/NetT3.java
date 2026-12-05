
import java.net.InetSocketAddress;
import java.net.Socket;
public class NetT3 {
  public static void main(String[] a) throws Exception {
    int ok = 0, fail = 0;
    for (int i = 0; i < 20; i++) {
      Socket s = new Socket();
      try {
        s.connect(new InetSocketAddress("183.194.190.141", 443), 3000);
        ok++;
      } catch (Exception e) {
        fail++;
        if (fail <= 2) System.out.println("fail" + i + ": " + e.getMessage() + " localPort=" + s.getLocalPort());
      } finally {
        try { s.close(); } catch (Exception ignored) {}
      }
    }
    System.out.println("ok=" + ok + " fail=" + fail);
  }
}
