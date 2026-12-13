import '../../domain/entities/camera_settings.dart';
import '../../domain/repositories/settings_repository.dart';
import '../datasources/local_settings_datasource.dart';

class SettingsRepositoryImpl implements SettingsRepository {
  SettingsRepositoryImpl(this._dataSource);

  final LocalSettingsDataSource _dataSource;

  @override
  Future<CameraSettings> load() async => _dataSource.load();

  @override
  Future<void> save(CameraSettings settings) => _dataSource.save(settings);
}
