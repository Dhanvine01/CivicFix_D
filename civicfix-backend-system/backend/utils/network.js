const os = require('os');

/**
 * Dynamically discovers non-internal IPv4 addresses on the host machine
 * (works on Windows 10/11 Wi-Fi/Ethernet adapters, macOS, and Linux).
 * @returns {Array<{ interfaceName: string, address: string }>}
 */
const getLocalIPv4Addresses = () => {
  const interfaces = os.networkInterfaces();
  const addresses = [];

  for (const [interfaceName, records] of Object.entries(interfaces)) {
    if (!Array.isArray(records)) continue;
    for (const record of records) {
      const isIPv4 = record.family === 'IPv4' || record.family === 4;
      if (isIPv4 && !record.internal) {
        addresses.push({
          interfaceName,
          address: record.address,
        });
      }
    }
  }

  return addresses;
};

/**
 * Logs startup network URLs so the Android app on the same Wi-Fi network
 * can easily connect without hardcoded IP addresses.
 */
const logNetworkAccessInfo = (port) => {
  const localAddresses = getLocalIPv4Addresses();
  console.log('============================================================');
  console.log(' CivicFix Backend Server Started');
  console.log('============================================================');
  console.log(` Local access:   http://localhost:${port}/api/health`);

  if (localAddresses.length === 0) {
    console.log(' LAN access:     No external IPv4 interface detected.');
  } else {
    for (const item of localAddresses) {
      console.log(
        ` LAN access (${item.interfaceName}): http://${item.address}:${port}/api/health`
      );
    }
  }
  console.log(' Android Emulator (AVD): http://10.0.2.2:' + port + '/api/health');
  console.log('============================================================');
};

module.exports = {
  getLocalIPv4Addresses,
  logNetworkAccessInfo,
};
