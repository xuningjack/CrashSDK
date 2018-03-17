package com.wanmei.crash.db;

import com.j256.ormlite.dao.RuntimeExceptionDao;
import com.j256.ormlite.stmt.DeleteBuilder;
import com.j256.ormlite.stmt.QueryBuilder;

import com.wanmei.crash.bean.DeviceInfo;

import java.sql.SQLException;
import java.util.List;




/**
 * Device相关数据库操作的工具类
 * @author Jack
 */
public class DeviceHelper {


    private RuntimeExceptionDao<DeviceInfo, Long> mDeviceDao;
    private DBHelper mDatabaseHelper;





    public DeviceHelper(DBHelper databaseHelper) {
        mDatabaseHelper = databaseHelper;
        if (mDeviceDao == null) {
            mDeviceDao = mDatabaseHelper.getRuntimeExceptionDao(DeviceInfo.class);
        }
    }

    /**
     * 获取设备信息列表，降序排列
     * @return
     * @throws SQLException
     */
    public List<DeviceInfo> getDeviceList() throws SQLException {
        QueryBuilder<DeviceInfo, Long> queryBuilder = mDeviceDao.queryBuilder();
        queryBuilder.orderBy(DeviceInfo.ID, false);
        return queryBuilder.query();
    }

    /**
     * 删除设备信息
     *
     * @return
     * @throws SQLException
     */
    public int deleteUploadedDevices() throws SQLException {
        DeleteBuilder<DeviceInfo, Long> deleteBuilder = mDeviceDao.deleteBuilder();
        return deleteBuilder.delete();
    }

    /**
     * 插入新数据
     *
     * @param deviceInfo
     * @return
     * @throws SQLException
     */
    public DeviceInfo insertUnUploadDevices(DeviceInfo deviceInfo) throws SQLException {
        return mDeviceDao.createIfNotExists(deviceInfo);
    }

}
