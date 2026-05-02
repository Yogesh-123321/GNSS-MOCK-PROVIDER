package com.example.gnssmockprovider.network;

import java.util.Map;

import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.Header;
import retrofit2.http.POST;

public interface DeviceService {

    @POST("devices/connect")
    Call<Void> connectDevice(
            @Header("Authorization") String token,
            @Body Map<String, String> body
    );

    @POST("devices/disconnect")
    Call<Void> disconnectDevice(
            @Header("Authorization") String token,
            @Body Map<String, String> body
    );
}