-- Optional demo fixtures. Executed transactionally only once by DemoDataInitializer.
-- No fixed primary keys; existing user/business records are never overwritten.
INSERT INTO sys_user(username,password,real_name,role,created_at)
SELECT 'user','$2a$10$BiYKOJIAztOB1Sahu6mVgO/EApGP635Guh4BR4pEzqvUROsrkn5SO','普通用户','USER',1700000000000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username='user');

INSERT INTO iot_product(name,code,category,description,protocol,properties,created_at)
SELECT '温湿度传感器', 'TEMP_HUMIDITY_SENSOR', 'sensor', '两参数温湿度传感器', 'MQTT',
 '[{"propertyKey":"temperature","name":"温度","dataType":"NUMBER","unit":"°C","min":20,"max":30},{"propertyKey":"humidity","name":"湿度","dataType":"NUMBER","unit":"%","min":40,"max":70}]',
 1700000000000 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM iot_product WHERE code='TEMP_HUMIDITY_SENSOR');

INSERT INTO iot_product(name,code,category,description,protocol,properties,created_at)
SELECT '智能插座', 'SMART_PLUG', 'switch', '带功率开关的智能插座', 'MQTT',
 '[{"propertyKey":"power","name":"功率","dataType":"NUMBER","unit":"W","min":0,"max":2200},{"propertyKey":"switch","name":"开关","dataType":"BOOLEAN"},{"propertyKey":"mode","name":"工作模式","dataType":"ENUM","enumValues":["COOL","HEAT","FAN"]}]',
 1700000000000 FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM iot_product WHERE code='SMART_PLUG');

INSERT IGNORE INTO iot_product (name, code, category, description, protocol, properties, created_at) VALUES
('Modbus温度传感器', 'MB-TEMP', 'sensor', 'Modbus TCP 温湿度示例(FC03 轮询,平台作主站)', 'MODBUS_TCP',
 '[{"propertyKey":"temperature","name":"温度","dataType":"NUMBER","unit":"°C","min":0,"max":100,"functionCode":3,"registerAddress":0,"registerLength":2,"modbusDataType":"FLOAT32","byteOrder":"ABCD"},{"propertyKey":"humidity","name":"湿度","dataType":"NUMBER","unit":"%","min":0,"max":100,"functionCode":3,"registerAddress":2,"registerLength":1,"modbusDataType":"UINT16","scale":0.1}]',
 1700000000000);

INSERT INTO iot_device(name,sn,product_id,status,enabled,description,created_at)
SELECT '客厅温湿度计','TH-001',p.id,'OFFLINE',1,'客厅环境监测',1700000000000 FROM iot_product p
WHERE p.code='TEMP_HUMIDITY_SENSOR' AND NOT EXISTS (SELECT 1 FROM iot_device WHERE sn='TH-001');

INSERT INTO iot_device(name,sn,product_id,status,enabled,description,created_at)
SELECT '卧室温湿度计','TH-002',p.id,'OFFLINE',1,'卧室环境监测',1700000000000 FROM iot_product p
WHERE p.code='TEMP_HUMIDITY_SENSOR' AND NOT EXISTS (SELECT 1 FROM iot_device WHERE sn='TH-002');

INSERT INTO iot_device(name,sn,product_id,status,enabled,description,created_at)
SELECT '客厅智能插座','SP-001',p.id,'OFFLINE',1,'客厅电视墙插座',1700000000000 FROM iot_product p
WHERE p.code='SMART_PLUG' AND NOT EXISTS (SELECT 1 FROM iot_device WHERE sn='SP-001');

INSERT INTO iot_device(name,sn,product_id,status,enabled,description,created_at)
SELECT 'Modbus模拟设备','MB-SIM-001',p.id,'OFFLINE',1,'本地Modbus模拟器示例设备',1700000000000 FROM iot_product p
WHERE p.code='MB-TEMP' AND NOT EXISTS (SELECT 1 FROM iot_device WHERE sn='MB-SIM-001');

INSERT INTO iot_alarm_rule(name,product_id,property_key,operator,threshold,level,enabled,description,created_at)
SELECT '温度过高告警',p.id,'temperature','>',28,'CRITICAL',1,'温度超过 28°C 触发严重告警',1700000000000
FROM iot_product p WHERE p.code='TEMP_HUMIDITY_SENSOR'
AND NOT EXISTS (SELECT 1 FROM iot_alarm_rule WHERE name='温度过高告警');

INSERT INTO iot_gateway(name,protocol,config,status,enabled,created_at,updated_at)
SELECT '本地Modbus模拟器', 'MODBUS_TCP',
 '{"host":"127.0.0.1","port":15020,"unitId":1,"pollIntervalMs":3000,"timeoutMs":2500}',
 'STOPPED', 1, 1700000000000, 1700000000000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM iot_gateway WHERE name='本地Modbus模拟器');

INSERT INTO iot_channel(gateway_id,name,device_sn,points,enabled,created_at,updated_at)
SELECT g.id,'Modbus模拟通道', 'MB-SIM-001',
 '[{"propertyKey":"temperature","functionCode":3,"registerAddress":0,"registerLength":2,"modbusDataType":"FLOAT32","byteOrder":"ABCD","bitIndex":null,"scale":1.0},{"propertyKey":"humidity","functionCode":3,"registerAddress":2,"registerLength":1,"modbusDataType":"UINT16","byteOrder":"ABCD","bitIndex":null,"scale":0.1},{"propertyKey":"int32val","functionCode":3,"registerAddress":4,"registerLength":2,"modbusDataType":"INT32","byteOrder":"ABCD","bitIndex":null,"scale":1.0},{"propertyKey":"uint32val","functionCode":3,"registerAddress":6,"registerLength":2,"modbusDataType":"UINT32","byteOrder":"ABCD","bitIndex":null,"scale":1.0}]',
 1, 1700000000000, 1700000000000 FROM iot_gateway g
WHERE g.name='本地Modbus模拟器' AND NOT EXISTS (SELECT 1 FROM iot_channel c WHERE c.gateway_id=g.id AND c.device_sn='MB-SIM-001' AND c.name='Modbus模拟通道');

INSERT INTO iot_gateway(name,protocol,config,status,enabled,created_at,updated_at)
SELECT '内嵌MQTT', 'MQTT',
 '{"brokerHost":"127.0.0.1","brokerPort":1883,"username":"","password":"","clientId":"","subscribeTopics":["iot/device/+/data"],"qos":1}',
 'STOPPED', 0, 1700000000000, 1700000000000 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM iot_gateway WHERE name='内嵌MQTT');

INSERT INTO iot_channel(gateway_id,name,device_sn,points,enabled,created_at,updated_at)
SELECT g.id,'内嵌MQTT示例通道', 'TH-001', '[]', 1, 1700000000000, 1700000000000 FROM iot_gateway g
WHERE g.name='内嵌MQTT' AND NOT EXISTS (SELECT 1 FROM iot_channel c WHERE c.gateway_id=g.id AND c.device_sn='TH-001' AND c.name='内嵌MQTT示例通道');
