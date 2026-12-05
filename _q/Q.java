
import java.sql.*;
public class Q {
  public static void main(String[] a) throws Exception {
    try (Connection c = DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/thesis_chamber","root","ThesisDev_2026!");
         Statement s = c.createStatement();
         ResultSet r = s.executeQuery("SELECT a.id, a.market_code, a.symbol, a.feed_status, (SELECT COUNT(*) FROM mkt_kline k WHERE k.market_code=a.market_code AND k.symbol=a.symbol AND k.interval_code='1D') AS d_bars, (SELECT c.config_value FROM sys_system_config c WHERE c.config_key=CONCAT('kline_full_history:',a.id)) AS full_hist FROM ast_asset a WHERE a.status='ACTIVE' ORDER BY a.id")) {
      while (r.next()) {
        System.out.println(r.getLong(1)+"\t"+r.getString(2)+"\t"+r.getString(3)+"\t"+r.getString(4)+"\t"+r.getLong(5)+"\t"+r.getString(6));
      }
    }
  }
}
