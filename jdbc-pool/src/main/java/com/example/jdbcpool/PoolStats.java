package com.example.jdbcpool;

/**
 * 连接池运行时快照。
 *
 * @param total     当前物理连接总数（空闲 + 使用中）
 * @param idle      当前空闲连接数
 * @param active    当前借出未归还的连接数
 * @param waiting   正在等待连接的线程数
 * @param created   累计创建的物理连接数
 * @param destroyed 累计销毁的物理连接数
 * @param closed    连接池是否已关闭
 */
public record PoolStats(int total, int idle, int active, int waiting,
                        long created, long destroyed, boolean closed) {
}
