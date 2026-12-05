
import java.sql.*;
public class Q2 {
  public static void main(String[] a) throws Exception {
    try (Connection c = DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/thesis_chamber","root","ThesisDev_2026!");
         Statement s = c.createStatement();
         ResultSet r = s.executeQuery("SELECT id, symbol, created_at FROM ast_asset WHERE id >= 38 ORDER BY id")) {
      while (r.next()) System.out.println(r.getLong(1)+"\t"+r.getString(2)+"\t"+r.getTimestamp(3));
    }
  }
}
