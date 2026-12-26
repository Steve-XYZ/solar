CREATE TABLE archive(DeviceId TEXT,Width INTEGER,T INTEGER,First INTEGER,Last INTEGER,I REAL,O REAL,C INTEGER,S0 REAL,N0 INTEGER,L0 REAL,H0 REAL,S1 REAL,N1 INTEGER,L1 REAL,H1 REAL,S2 REAL,N2 INTEGER,L2 REAL,H2 REAL,S3 REAL,N3 INTEGER,L3 REAL,H3 REAL,S4 REAL,N4 INTEGER,L4 REAL,H4 REAL,S5 REAL,N5 INTEGER,L5 REAL,H5 REAL,S6 REAL,N6 INTEGER,L6 REAL,H6 REAL,S7 REAL,N7 INTEGER,L7 REAL,H7 REAL,S8 REAL,N8 INTEGER,L8 REAL,H8 REAL,S9 REAL,N9 INTEGER,L9 REAL,H9 REAL,S10 REAL,N10 INTEGER,L10 REAL,H10 REAL,S11 REAL,N11 INTEGER,L11 REAL,H11 REAL,S12 REAL,N12 INTEGER,L12 REAL,H12 REAL,S13 REAL,N13 INTEGER,L13 REAL,H13 REAL, PRIMARY KEY(DeviceId,Width,T)) WITHOUT ROWID;
INSERT INTO "archive" VALUES('LAB',60000,1797397140000,1797397195377,1797397197377,0.0,0.28472330717638461,2000,-1537.5070304443827,3,-520.0,-505.00624921879648,234.0,3,78.0,78.0,79.710000000000008,3,26.57,26.57,94.5,3,31.5,31.5,702.0,3,234.0,234.0,27.0,3,9.0,9.0,9.9599999999999991,3,3.32,3.32,9.957,3,3.319,3.319,9.969,3,3.323,3.323,9.948,3,3.316,3.316,9.9750000000000014,3,3.325,3.325,9.957,3,3.319,3.319,9.963000000000001,3,3.321,3.321,9.9660000000000011,3,3.322,3.322);
INSERT INTO "archive" VALUES('LAB',900000,1797396300000,1797397195377,1797397197377,0.0,0.28472330717638461,2000,-1537.5070304443827,3,-520.0,-505.00624921879648,234.0,3,78.0,78.0,79.710000000000008,3,26.57,26.57,94.5,3,31.5,31.5,702.0,3,234.0,234.0,27.0,3,9.0,9.0,9.9599999999999991,3,3.32,3.32,9.957,3,3.319,3.319,9.969,3,3.323,3.323,9.948,3,3.316,3.316,9.9750000000000014,3,3.325,3.325,9.957,3,3.319,3.319,9.963000000000001,3,3.321,3.321,9.9660000000000011,3,3.322,3.322);
INSERT INTO "archive" VALUES('LAB',3600000,1797393600000,1797397195377,1797397197377,0.0,0.28472330717638461,2000,-1537.5070304443827,3,-520.0,-505.00624921879648,234.0,3,78.0,78.0,79.710000000000008,3,26.57,26.57,94.5,3,31.5,31.5,702.0,3,234.0,234.0,27.0,3,9.0,9.0,9.9599999999999991,3,3.32,3.32,9.957,3,3.319,3.319,9.969,3,3.323,3.323,9.948,3,3.316,3.316,9.9750000000000014,3,3.325,3.325,9.957,3,3.319,3.319,9.963000000000001,3,3.321,3.321,9.9660000000000011,3,3.322,3.322);
CREATE TABLE "battery_events" (
"Id" integer primary key autoincrement not null ,
"DeviceId" varchar ,
"TimestampUnixMilliseconds" integer ,
"Code" varchar ,
"Description" varchar );
CREATE TABLE "connection_sessions" (
"Id" integer primary key autoincrement not null ,
"DeviceId" varchar ,
"StartedUnixMilliseconds" integer ,
"EndedUnixMilliseconds" integer ,
"EndReason" varchar ,
"EstimatedChargedWattHours" float ,
"EstimatedDischargedWattHours" float );
INSERT INTO "connection_sessions" VALUES(1,'LAB',1797397195377,1797397198377,'Lab',0.0,0.28472330717638461);
CREATE TABLE "devices" (
"DeviceId" varchar primary key not null ,
"BleName" varchar ,
"Rssi" integer ,
"FirmwareVersion" varchar ,
"HardwareVersion" varchar ,
"CellCount" integer ,
"NominalCapacityAh" float ,
"FirstConnectedUnixMilliseconds" integer ,
"LastConnectedUnixMilliseconds" integer );
CREATE TABLE "diagnostics" (
"Id" integer primary key autoincrement not null ,
"TimestampUnixMilliseconds" integer ,
"Direction" integer ,
"Message" varchar ,
"Hex" varchar );
CREATE TABLE flows(DeviceId TEXT,Session INTEGER,t INTEGER,endMs INTEGER,sign INTEGER,wh REAL, PRIMARY KEY(DeviceId,Session,t,sign)) WITHOUT ROWID;
INSERT INTO "flows" VALUES('LAB',1,1797397195377,1797397197377,-1,0.28472330717638461);
CREATE TABLE "snapshots" (
"Id" integer primary key autoincrement not null ,
"DeviceId" varchar ,
"TimestampUnixMilliseconds" integer ,
"StateOfChargePercent" float ,
"StateOfHealthPercent" float ,
"PackVoltageVolts" float ,
"CurrentAmps" float ,
"PowerWatts" float ,
"RemainingCapacityAh" float ,
"FullCapacityAh" float ,
"DesignedCapacityAh" float ,
"CycleCount" integer ,
"CellVoltagesJson" varchar ,
"TemperaturesJson" varchar ,
"CellDeltaMillivolts" float ,
"ChargeState" integer ,
"AlarmsJson" varchar ,
"DataQuality" integer ,
"IsStale" integer ,
"Session" integer ,
"InWh" float ,
"OutWh" float ,
"Covered" integer ,
"PeakTemp" float ,
"Reused" integer ,
"CellsTime" integer ,
"Sensors" varchar ,
"Packs" integer ,
"MinT" float ,
"MaxT" float );
INSERT INTO "snapshots" VALUES(1,'LAB',1797397195377,78.0,99.0,26.57,-19.570944674444863,-520.0,234.0,NULL,300.0,127,'[3.32,3.319,3.323,3.316,3.325,3.319,3.321,3.322]','[26.2,27,26.8,31.5,25.1]',9.0,2,'[]',2,0,1,NULL,NULL,NULL,31.5,0,1797397195377,'[26.2,null,27,26.8,31.5,25.1]',1,NULL,NULL);
INSERT INTO "snapshots" VALUES(2,'LAB',1797397196377,78.0,99.0,26.57,-19.288700836491767,-512.50078122558625,234.0,NULL,300.0,127,'[3.32,3.319,3.323,3.316,3.325,3.319,3.321,3.322]','[26.2,27,26.8,31.5,25.1]',9.0,2,'[]',2,0,1,0.0,0.14340288628133144,1000,31.5,0,1797397196377,'[26.2,null,27,26.8,31.5,25.1]',1,NULL,NULL);
INSERT INTO "snapshots" VALUES(3,'LAB',1797397197377,78.0,99.0,26.57,-19.006633391749961,-505.00624921879648,234.0,NULL,300.0,127,'[3.32,3.319,3.323,3.316,3.325,3.319,3.321,3.322]','[26.2,27,26.8,31.5,25.1]',9.0,2,'[]',2,0,1,0.0,0.14132042089505315,1000,31.5,0,1797397197377,'[26.2,null,27,26.8,31.5,25.1]',1,NULL,NULL);
CREATE INDEX "snapshots_DeviceId" on "snapshots"("DeviceId");
CREATE INDEX "snapshots_TimestampUnixMilliseconds" on "snapshots"("TimestampUnixMilliseconds");
CREATE INDEX "diagnostics_TimestampUnixMilliseconds" on "diagnostics"("TimestampUnixMilliseconds");
CREATE INDEX "connection_sessions_DeviceId" on "connection_sessions"("DeviceId");
CREATE INDEX "battery_events_DeviceId" on "battery_events"("DeviceId");
CREATE INDEX "battery_events_TimestampUnixMilliseconds" on "battery_events"("TimestampUnixMilliseconds");
CREATE INDEX flow_time ON flows(DeviceId,endMs);
CREATE INDEX history_time ON snapshots(DeviceId,TimestampUnixMilliseconds);
CREATE INDEX session_time ON snapshots(Session,TimestampUnixMilliseconds);
PRAGMA user_version=3;
