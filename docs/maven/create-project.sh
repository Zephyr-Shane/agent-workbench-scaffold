mvn archetype:generate
-DarchetypeGroupId=cn.szenith.ai
-DarchetypeArtifactId=agent-workbench-scaffold-archetype
-DarchetypeVersion=1.0
-X -DarchetypeCatalog=local

mvn archetype:generate -X -DarchetypeCatalog=local
