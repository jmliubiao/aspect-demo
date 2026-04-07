package org.example.service;

import org.example.smt.NeedSplitParam;
import org.example.smt.SplitWorkAnnotation;
import org.example.smt.ThreadPoolEnum;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class UserService {
    @Autowired
    private DataSource dataSource;  // 注入数据源，而不是手动创建连接

    public Connection getConnection() throws SQLException {
        // 从连接池获取连接
        return dataSource.getConnection();
    }

    @SplitWorkAnnotation(setThreadPool = ThreadPoolEnum.LIST_VALUE_LE_TIME_EXECUTOR_SERVICE, splitLimit = 10, splitGroupNum = 5, shardsNum = 1)
    public List<MyUser> GetUserByIds(@NeedSplitParam Set<Integer> userIds){
        List<MyUser> users = new ArrayList<>();
        var ids = userIds.stream().map(String::valueOf).collect(Collectors.joining(","));


        // 如果有分表则可以根据user % shardsNum 作为表名。userIds 中的所以有id 都在同一个分表中。
        // String sql = "SELECT * FROM users_${num} where id in("+ids+")";
        String sql = "SELECT * FROM users where id in("+ids+")";
        System.out.println("sql:"+sql);
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {

            while (rs.next()) {
                MyUser user = new MyUser();
                user.setId(rs.getInt("id"));
                user.setUsername(rs.getString("username"));
                users.add(user);
            }

        } catch (SQLException e) {
            e.printStackTrace();
        }

        return users;
    }

    class MyUser{
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public   int id;
        public String username;

        @Override
        public String toString() {
            return "MyUser{" +
                    "id=" + id +
                    ", username='" + username + '\'' +
                    '}';
        }
    }
}
